// SPDX-License-Identifier: LGPL-2.1-or-later
import CryptoKit
import Darwin
import Foundation

public enum TransferError: Error, Equatable, Sendable {
    case invalid, password, access, conflict, unsupported, tooLarge, sensitive, empty
}

/// A single advisory lock covers keyboard edits and imports across processes.
/// Each file authenticates its purpose. An interrupted import is rolled back
/// before the next write. Read-only clients never repair or create anything.
struct DataVault: Sendable {
    let root: URL
    var testingKey: SymmetricKey?
    private var directory: URL { root.appending(path: "Personal", directoryHint: .isDirectory) }
    private var journal: URL { directory.appending(path: ".pending") }

    private func key(create: Bool) throws -> SymmetricKey {
        if let testingKey { return testingKey }
        let keychain = DeviceKeychain.personal
        if let data = try keychain.read() {
            guard data.count == 32 else { throw TransferError.access }
            return SymmetricKey(data: data)
        }
        // Missing or inaccessible keys must never split an existing vault
        // between old and new keys, even on a write to a different file.
        guard create, try canCreateKey() else { throw TransferError.access }
        let key = SymmetricKey(size: .bits256)
        try keychain.save(key.withUnsafeBytes { Data($0) })
        guard let data = try keychain.read(), data.count == 32 else { throw TransferError.access }
        return SymmetricKey(data: data)
    }

    func canCreateKey() throws -> Bool {
        try FileManager.default.contentsOfDirectory(atPath: directory.path).allSatisfy { $0 == ".DS_Store" }
    }

    func locked<T>(write: Bool = true, _ body: () throws -> T) throws -> T {
        if write {
            var folder = directory
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true,
                                                     attributes: [.posixPermissions: 0o700])
            var resources = URLResourceValues()
            resources.isExcludedFromBackup = true
            try folder.setResourceValues(resources)
        } else if !FileManager.default.fileExists(atPath: directory.path) { return try body() }
        let fd = open(directory.path, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC)
        guard fd >= 0 else { throw TransferError.access }
        defer { close(fd) }
        guard flock(fd, (write ? LOCK_EX : LOCK_SH) | LOCK_NB) == 0 else { throw TransferError.conflict }
        if FileManager.default.fileExists(atPath: journal.path) {
            guard write else { throw TransferError.conflict }
            try rollback()
        }
        return try body()
    }

    // Compare encrypted bytes, including the random nonce, so even a rewrite
    // with the same plaintext invalidates an earlier preview or sync draft.
    func revision(_ name: String) throws -> String {
        let url = directory.appending(path: name)
        guard FileManager.default.fileExists(atPath: url.path) else { return "" }
        return try Data(contentsOf: url, options: .mappedIfSafe).transferDigest
    }

    func read<T: Decodable>(_ name: String, default empty: T) throws -> T {
        let url = directory.appending(path: name)
        guard FileManager.default.fileExists(atPath: url.path) else { return empty }
        let data = try Data(contentsOf: url, options: .mappedIfSafe)
        let plain = try AES.GCM.open(.init(combined: data), using: key(create: false), authenticating: Data(name.utf8))
        return try JSONDecoder().decode(T.self, from: plain)
    }

    func encode<T: Encodable>(_ value: T, name: String) throws -> Data {
        let data = try JSONEncoder().encode(value)
        let box = try AES.GCM.seal(data, using: key(create: true), authenticating: Data(name.utf8))
        guard let result = box.combined else { throw TransferError.invalid }
        return result
    }

    func save<T: Encodable>(_ value: T, name: String) throws {
        try encode(value, name: name).write(to: directory.appending(path: name), options: .atomic)
    }

    private func target(_ name: String) throws -> URL {
        let segments = name.components(separatedBy: "/")
        let personal = segments.count == 2 && segments[0] == "Personal"
        let snapshot = segments.count == 4 && segments[0] == "RimeUser" && segments[1] == "sync"
            && segments[2].wholeMatch(of: /import-[a-f0-9]{64}/) != nil && segments[3].hasSuffix(".userdb.txt")
        guard personal || snapshot,
              segments.allSatisfy({ BackupZIP.validSegment($0) && !$0.hasPrefix(".") }) else {
            throw TransferError.invalid
        }
        var url = root
        for (index, segment) in segments.enumerated() {
            url.append(path: segment)
            var info = stat()
            if lstat(url.path, &info) != 0 {
                guard errno == ENOENT else { throw TransferError.access }
                continue
            }
            let expected = index == segments.count - 1 ? S_IFREG : S_IFDIR
            guard info.st_mode & S_IFMT == expected else { throw TransferError.invalid }
        }
        return url
    }

    func discardSyncInbox(_ name: String) {
        guard name.hasPrefix(".rime-inbox-"), BackupZIP.validSegment(name) else { return }
        try? FileManager.default.removeItem(at: directory.appending(path: name))
    }

    func replace(_ files: [String: Data], applying action: () throws -> Void = {}) throws {
        guard !files.isEmpty else { throw TransferError.empty }
        let fm = FileManager.default
        var before = [String: Data]()
        for name in files.keys {
            let url = try target(name)
            if fm.fileExists(atPath: url.path) { before[name] = try Data(contentsOf: url) }
        }
        let state = RestoreState(paths: Array(files.keys), originals: before)
        try save(state, name: ".pending")
        do {
            for (name, data) in files {
                let url = try target(name)
                try fm.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
                try data.write(to: url, options: .atomic)
                guard try Data(contentsOf: url) == data else { throw TransferError.invalid }
            }
            try action()
            try fm.removeItem(at: journal)
        } catch {
            try rollback()
            throw error
        }
    }

    private struct RestoreState: Codable {
        let paths: [String]
        let originals: [String: Data]
    }

    private func rollback() throws {
        let state = try read(".pending", default: RestoreState(paths: [], originals: [:]))
        for name in state.paths {
            let url = try target(name)
            if let data = state.originals[name] { try data.write(to: url, options: .atomic) }
            else if FileManager.default.fileExists(atPath: url.path) { try FileManager.default.removeItem(at: url) }
        }
        try FileManager.default.removeItem(at: journal)
    }
}
