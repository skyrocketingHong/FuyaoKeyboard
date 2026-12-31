// SPDX-License-Identifier: LGPL-2.1-or-later
#if os(macOS)
import Foundation
import RimeKit

public enum RimeFolderError: Error { case inputUnavailable, mergeFailed, deviceNameConflict, deviceNamePending }

/// Only the settings app can resolve the user's folder bookmark. The IME
/// owns the active Rime databases. Notifications convey no data or authority.
public enum RimeSyncRequest {
    private static let wake = Notification.Name("FuyaoKeyboard.RimeSyncRequest")
    private static func request(_ root: URL) -> URL { root.appending(path: ".rime-request") }
    private static func receipt(_ root: URL, _ token: String) -> URL { root.appending(path: ".rime-receipt-" + token) }
    private static func inbox(_ token: String) -> String { ".rime-inbox-" + token }
    private struct Transfer: Codable {
        let files: [String: Data]
        let deviceName: String?
    }

    @MainActor public static func observe() {
        _ = DistributedNotificationCenter.default().addObserver(forName: wake, object: nil, queue: .main) { _ in
            Task { @MainActor in
                let root = KeyboardStorage.sharedRoot
                guard FileManager.default.fileExists(atPath: request(root).path),
                      KeyboardStorage.defaults.bool(forKey: "personalLearning"),
                      !KeyboardStorage.defaults.bool(forKey: "remoteInput"),
                      SchemeStore.shared.input.mode != .apple, let shared = SchemeStore.current else { return }
                fulfill(root: root, shared: shared)
            }
        }
    }

    /// A pending request is also checked on entering a learnable input session,
    /// including when the input method had not yet launched at notification time.
    @MainActor static func fulfill(root: URL, shared: URL) {
        fulfill(vault: DataVault(root: root), shared: shared)
    }

    @MainActor static func fulfill(vault: DataVault, shared: URL) {
        let root = vault.root
        let engine = RimeEngine.shared
        let file = request(root)
        guard engine.isIdle, FileManager.default.fileExists(atPath: file.path),
              let flags = try? file.resourceValues(forKeys:
            [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey, .contentModificationDateKey]),
            flags.isRegularFile == true, flags.isSymbolicLink != true, flags.fileSize == 36,
            let modified = flags.contentModificationDate, abs(modified.timeIntervalSinceNow) < 90,
            let token = try? String(contentsOf: file, encoding: .utf8), UUID(uuidString: token) != nil
        else { return }
        let result = receipt(root, token)
        guard !FileManager.default.fileExists(atPath: result.path) else { return }
        do {
            try engine.start(shared: shared, user: root.appending(path: "RimeUser"), learningEnabled: true)
            try vault.locked {
                guard let transfer = try vault.read(inbox(token), default: Transfer?.none) else {
                    throw TransferError.conflict
                }
                let staged = try RimeSnapshots(files: transfer.files).staged()
                @MainActor func merge() throws {
                    guard try String(contentsOf: file, encoding: .utf8) == token else { throw TransferError.conflict }
                    try RimeSnapshots.withDeviceName(transfer.deviceName, root: root) {
                        // Open the first user dictionary only after resolving its native user ID.
                        let session = try engine.makeSession()
                        session.close()
                        try engine.syncUserData()
                    }
                }
                if staged.isEmpty { try merge() }
                else { try vault.replace(staged, applying: merge) }
            }
            try Data(token.utf8).write(to: result, options: .atomic)
        } catch RimeFolderError.deviceNameConflict {
            try? Data(("conflict:" + token).utf8).write(to: result, options: .atomic)
        } catch {
            try? Data(("!" + token).utf8).write(to: result, options: .atomic)
        }
    }

    static func run(vault: DataVault, snapshots: RimeSnapshots, deviceName: String? = nil, allowed: @Sendable () -> Bool,
                    notify: @Sendable () async -> Void = {
                        DistributedNotificationCenter.default().postNotificationName(wake, object: nil, userInfo: nil,
                                                                                       deliverImmediately: true)
                    }) async throws {
        let token = UUID().uuidString
        let file = request(vault.root)
        let response = receipt(vault.root, token)
        // Keep unconsumed snapshots out of Rime's permanent scan path and
        // the history index until an eligible, idle input method handles them.
        try vault.locked {
            guard allowed() else { throw TransferError.access }
            try Task.checkCancellation()
            try vault.save(Transfer(files: snapshots.files, deviceName: deviceName), name: inbox(token))
        }
        defer {
            if (try? String(contentsOf: file, encoding: .utf8)) == token { try? FileManager.default.removeItem(at: file) }
            try? FileManager.default.removeItem(at: response)
            vault.discardSyncInbox(inbox(token))
        }
        try Data(token.utf8).write(to: file, options: .atomic)
        for step in 0..<200 {
            try Task.checkCancellation()
            guard allowed() else { throw TransferError.access }
            if let result = try? String(contentsOf: response, encoding: .utf8) {
                if result == token { return }
                if result == "conflict:" + token { throw RimeFolderError.deviceNameConflict }
                if result == "!" + token { throw RimeFolderError.mergeFailed }
            }
            if step.isMultiple(of: 10) { await notify() }
            try await Task.sleep(for: .milliseconds(150))
        }
        throw RimeFolderError.inputUnavailable
    }
}

/// Mirrors librime's <sync_dir>/<installation_id>/<name>.userdb.txt layout.
/// Other files, including other clients' configuration and metadata, stay put.
struct RimeFolderSync: Sendable {
    let vault: DataVault
    let directory: URL
    let cipher: BackupCipher?
    let allowed: @Sendable () -> Bool
    var deviceName: String?
    var background = false
    private static let modelName = "keyboard-ranking-v1.bin"

    private struct Attachment: Codable {
        let version: Int
        let device: String
        let cleared: LearningStamp?
        let model: PersonalRanking.Version?
    }

    private func check() throws {
        try Task.checkCancellation()
        guard allowed() else { throw TransferError.access }
    }

    private func read(_ url: URL, limit: Int) throws -> Data {
        try check()
        // An atomic replacement can change the length behind an existing URL.
        var url = url
        url.removeAllCachedResourceValues()
        let info = try url.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey])
        guard info.isRegularFile == true, info.isSymbolicLink != true, let size = info.fileSize,
              size > 0, size <= limit else { throw TransferError.invalid }
        let file = try FileHandle(forReadingFrom: url)
        defer { try? file.close() }
        guard let bytes = try file.read(upToCount: size + 1), bytes.count == size else { throw TransferError.conflict }
        return bytes
    }

    private func validateDirectory(_ folder: URL) throws {
        let info = try folder.resourceValues(forKeys: [.isDirectoryKey, .isSymbolicLinkKey])
        guard info.isDirectory == true, info.isSymbolicLink != true else { throw TransferError.invalid }
    }

    func run(synchronize: @Sendable (RimeSnapshots) async throws -> Void) async throws {
        try check()
        let fm = FileManager.default
        try validateDirectory(directory)
        let destination = directory.resolvingSymlinksInPath().standardizedFileURL.path
        let home = vault.root.resolvingSymlinksInPath().standardizedFileURL.path
        guard destination != home, !destination.hasPrefix(home + "/") else { throw TransferError.invalid }
        let installation = vault.root.appending(path: "RimeUser/installation.yaml")
        let priorDevice = fm.fileExists(atPath: installation.path) ? try RimeSnapshots.installationID(root: vault.root) : nil
        let renaming = deviceName != nil && deviceName != priorDevice
        if let deviceName {
            guard SyncPlan.validRimeDeviceName(deviceName) else { throw TransferError.invalid }
            guard !renaming || !background else { throw RimeFolderError.deviceNamePending }
        }
        var observed = [String: String]()
        var incoming = RimeSnapshots()
        var merged = LearningPacket()
        var models = [Attachment]()
        var budget = BackupZIP.limit
        var peers = 0

        let folders = try fm.contentsOfDirectory(at: directory, includingPropertiesForKeys: [.isDirectoryKey, .isSymbolicLinkKey],
                                                 options: [.skipsHiddenFiles])
        if renaming, let deviceName, folders.contains(where: {
            $0.lastPathComponent.caseInsensitiveCompare(deviceName) == .orderedSame
        }) { throw RimeFolderError.deviceNameConflict }
        for folder in folders.sorted(by: { $0.path < $1.path }) {
            let device = folder.lastPathComponent
            guard RimeSnapshots.validDevice(device) else { continue }
            let flags = try folder.resourceValues(forKeys: [.isDirectoryKey, .isSymbolicLinkKey])
            guard flags.isSymbolicLink != true else { throw TransferError.invalid }
            guard flags.isDirectory == true else { continue }
            peers += 1
            guard peers <= 128 else { throw TransferError.tooLarge }
            for url in try fm.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil, options: [.skipsHiddenFiles]) {
                let name = url.lastPathComponent
                if name.hasSuffix(".userdb.txt") {
                    guard incoming.files.count < 4096 else { throw TransferError.tooLarge }
                    let data = try read(url, limit: min(budget, 32 << 20))
                    budget -= data.count
                    observed[device + "/" + name] = data.transferDigest
                    incoming.files[device + "/" + name] = try RimeSnapshots.validate(data, name: name)
                } else if let cipher, name == RimeSnapshots.attachment || name == Self.modelName {
                    let data = try read(url, limit: min(budget, name == Self.modelName ? 8 << 20 : BackupZIP.limit))
                    budget -= data.count
                    observed[device + "/" + name] = data.transferDigest
                    let plain = try cipher.open(data, purpose: name)
                    if name == RimeSnapshots.attachment {
                        try merged.merge(JSONDecoder().decode(LearningPacket.self, from: plain))
                    } else {
                        let item = try JSONDecoder().decode(Attachment.self, from: plain)
                        guard item.version == 1, item.device == device, item.cleared?.valid != false else { throw TransferError.invalid }
                        try item.model?.validateForSync()
                        if device != priorDevice { models.append(item) }
                    }
                }
            }
        }
        try check()
        try await synchronize(incoming)
        try check()
        let device = try RimeSnapshots.installationID(root: vault.root)
        if let expected = deviceName ?? priorDevice, expected != device { throw TransferError.conflict }
        let local = try RimeSnapshots.local(root: vault.root)
        var outgoing = [String: Data]()
        for (name, bytes) in local.files {
            guard name.hasPrefix(device + "/") else { throw TransferError.conflict }
            outgoing[String(name.dropFirst(device.count + 1))] = bytes
        }
        var updates = [String: Data]()
        var revisions = [String: String]()
        if let cipher {
            let (packet, model) = try vault.locked {
                var state = try vault.read(LexiconState.name, default: LexiconState())
                let priorEpoch = state.packet.prefs.cleared
                try state.merge(merged)
                let epoch = state.packet.prefs.cleared
                let fallback = models.filter { $0.cleared == epoch }.compactMap(\.model)
                    .max { ($0.date ?? .distantPast) < ($1.date ?? .distantPast) }
                let ranking = try PersonalRanking(vault: vault).syncModels(peer: fallback, cleared: epoch != priorEpoch)
                updates["Personal/" + LexiconState.name] = try vault.encode(state, name: LexiconState.name)
                updates["Personal/" + PersonalRanking.filename] = ranking.encoded
                for name in [LexiconState.name, PersonalRanking.filename] { revisions[name] = try vault.revision(name) }
                return (state.packet, Attachment(version: 1, device: device, cleared: epoch, model: ranking.local))
            }
            outgoing[RimeSnapshots.attachment] = try cipher.seal(packet.checkpoint(), purpose: RimeSnapshots.attachment)
            if model.model != nil || observed[device + "/" + Self.modelName] != nil {
                outgoing[Self.modelName] = try cipher.seal(JSONEncoder().encode(model), purpose: Self.modelName)
            }
        }
        func ensureCurrent() throws {
            for (name, revision) in revisions where try vault.revision(name) != revision { throw TransferError.conflict }
        }
        let own = directory.appending(path: device)
        try check()
        if renaming && fm.fileExists(atPath: own.path) { throw RimeFolderError.deviceNameConflict }
        if !fm.fileExists(atPath: own.path) { try fm.createDirectory(at: own, withIntermediateDirectories: false) }
        try validateDirectory(own)
        try vault.locked(write: false, ensureCurrent)
        for (name, data) in outgoing.sorted(by: { $0.key < $1.key }) {
            try check()
            try validateDirectory(own)
            let url = own.appending(path: name)
            let original = observed[device + "/" + name]
            if fm.fileExists(atPath: url.path) {
                let old = try read(url, limit: BackupZIP.limit)
                if old == data { continue }
                guard old.transferDigest == original else { throw TransferError.conflict }
            } else if original != nil { throw TransferError.conflict }
            try data.write(to: url, options: .atomic)
            guard try read(url, limit: data.count) == data else { throw TransferError.conflict }
        }
        if !updates.isEmpty {
            try vault.locked {
                try check()
                try ensureCurrent()
                try vault.replace(updates)
            }
        }
    }
}
#endif
