// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

public struct SyncPlan: Codable, Sendable {
    public var source = UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased()
    public var label = ""
    public var address = ""
    public var username = ""
    public var secret = ""
    public var passphrase = ""
    public var folder: Data?
    public var wifiOnly = true
    public var dictionaries = false
    // nil preserves the encrypted protocol used by previously saved plans.
    public var rimeLearning: Bool?
    #if os(macOS)
    // nil keeps the existing installation ID, including plans saved before
    // native device naming was available. Never reuse a WebDAV display label.
    public var rimeDeviceName: String?

    public static func currentRimeDeviceName(root: URL) -> String? {
        try? RimeSnapshots.installationID(root: root)
    }

    public static func validRimeDeviceName(_ name: String) -> Bool {
        RimeSnapshots.validDevice(name) && name == name.trimmingCharacters(in: .whitespacesAndNewlines)
            && name.lowercased().wholeMatch(of: /import-[a-f0-9]{64}/) == nil
    }
    #endif
    public var scheduled = false
    public var lastSuccess: Date?

    public init() {}

    public mutating func select(_ url: URL) throws {
        let granted = url.startAccessingSecurityScopedResource()
        defer { if granted { url.stopAccessingSecurityScopedResource() } }
        guard try url.resourceValues(forKeys: [.isDirectoryKey]).isDirectory == true else { throw TransferError.access }
        #if os(macOS)
        folder = try url.bookmarkData(options: KeyboardStorage.localDomain == nil ? .withSecurityScope : [], includingResourceValuesForKeys: nil, relativeTo: nil)
        #else
        folder = try url.bookmarkData(options: .minimalBookmark, includingResourceValuesForKeys: nil, relativeTo: nil)
        #endif
        address = ""
        username = ""
        secret = ""
    }

    public func directory() throws -> URL? {
        guard let folder else { return nil }
        var stale = false
        #if os(macOS)
        let options: URL.BookmarkResolutionOptions = KeyboardStorage.localDomain == nil ? [.withSecurityScope, .withoutUI] : [.withoutUI]
        #else
        let options: URL.BookmarkResolutionOptions = [.withoutUI]
        #endif
        let url = try URL(resolvingBookmarkData: folder, options: options, relativeTo: nil, bookmarkDataIsStale: &stale)
        guard !stale else { throw TransferError.access }
        return url
    }

    func storage() throws -> SyncStorage {
        #if os(macOS)
        if let rimeLearning {
            if let rimeDeviceName, !Self.validRimeDeviceName(rimeDeviceName) { throw TransferError.invalid }
            guard let url = try directory(), address.isEmpty, username.isEmpty, secret.isEmpty else { throw TransferError.invalid }
            guard !rimeLearning || BackupCipher.valid(passphrase) else { throw TransferError.password }
            return .directory(url)
        }
        #endif
        guard source.wholeMatch(of: /[a-f0-9]{32}/) != nil, label.contains(where: { !$0.isWhitespace }),
              label.utf16.count <= 48, label.rangeOfCharacter(from: .controlCharacters) == nil,
              BackupCipher.valid(passphrase) else { throw TransferError.invalid }
        if let url = try directory() {
            guard address.isEmpty, username.isEmpty, secret.isEmpty else { throw TransferError.invalid }
            return .directory(url)
        }
        return .dav(try SyncDAV(directory: address, username: username, password: secret, wifiOnly: wifiOnly))
    }
}

/// A foreground sync and a system-scheduled sync share the same publication
/// lock. Never put the server address, bookmark, passwords or device in logs.
public actor SyncCoordinator {
    public static let shared = SyncCoordinator()
    private var keychain: DeviceKeychain {
        get throws {
            guard let group = Bundle.main.object(forInfoDictionaryKey: "FuyaoTransferKeychainGroup") as? String,
                  !group.isEmpty else { throw TransferError.access }
            return DeviceKeychain(service: "FuyaoKeyboard.sync.v1", group: group)
        }
    }
    private var busy = false

    public func plan() throws -> SyncPlan? {
        guard let bytes = try keychain.read("plan") else { return nil }
        return try JSONDecoder().decode(SyncPlan.self, from: bytes)
    }

    public func save(_ value: SyncPlan) throws -> SyncPlan {
        guard !busy else { throw TransferError.conflict }
        _ = try value.storage()
        var plan = value
        if plan.rimeLearning == false { plan.passphrase = "" }
        if let old = try self.plan() {
            if old.address != value.address || old.folder != value.folder || old.rimeLearning != value.rimeLearning {
                plan.source = SyncPlan().source
                plan.lastSuccess = nil
            } else {
                plan.source = old.source
            }
            #if os(macOS)
            if old.rimeDeviceName != plan.rimeDeviceName { plan.lastSuccess = nil }
            #endif
        }
        try keychain.save(JSONEncoder().encode(plan), account: "plan", replace: true)
        return plan
    }

    public func disconnect() throws {
        guard !busy else { throw TransferError.conflict }
        try keychain.remove("plan")
    }

    public func run(root: URL, background: Bool, allowed: @escaping @Sendable () -> Bool) async throws -> SyncPlan {
        guard !busy else { throw TransferError.conflict }
        guard var plan = try plan(), allowed() else { throw TransferError.access }
        if background && (!plan.scheduled || (plan.lastSuccess?.timeIntervalSinceNow ?? -.infinity) > -21_600) {
            return plan
        }
        busy = true
        defer { busy = false }
        let vault = DataVault(root: root)
        let storage = try plan.storage()
        var folder: URL?
        if case .directory(let directory) = storage { folder = directory }
        let granted = folder?.startAccessingSecurityScopedResource() == true
        #if os(macOS)
        if folder != nil && !granted && KeyboardStorage.localDomain == nil { throw TransferError.access }
        #else
        if folder != nil && !granted { throw TransferError.access }
        #endif
        defer { if granted { folder?.stopAccessingSecurityScopedResource() } }
        #if os(macOS)
        if let learning = plan.rimeLearning, let folder {
            let cipher = learning ? BackupCipher(password: plan.passphrase) : nil
            let name = plan.rimeDeviceName
            try await RimeFolderSync(vault: vault, directory: folder, cipher: cipher, allowed: allowed,
                                     deviceName: name, background: background).run { snapshots in
                try await RimeSyncRequest.run(vault: vault, snapshots: snapshots, deviceName: name, allowed: allowed)
            }
        } else {
            try await exchange(plan, vault: vault, storage: storage, allowed: allowed)
        }
        #else
        try await exchange(plan, vault: vault, storage: storage, allowed: allowed)
        #endif
        plan.lastSuccess = .now
        try keychain.save(JSONEncoder().encode(plan), account: "plan", replace: true)
        return plan
    }

    private func exchange(_ plan: SyncPlan, vault: DataVault, storage: SyncStorage,
                          allowed: @escaping @Sendable () -> Bool) async throws {
        let name = "sync-" + plan.source
        let previous = try vault.locked { try vault.read(name, default: SyncIndex(heads: [])) }
        let exchange = LearningExchange(vault: vault, storage: storage, cipher: BackupCipher(password: plan.passphrase),
                                        source: plan.source, label: plan.label, dictionaries: plan.dictionaries,
                                        allowed: allowed)
        _ = try await exchange.run(previous: previous)
        if plan.dictionaries { KeyboardStorage.defaults.set(true, forKey: "syncRime") }
    }
}
