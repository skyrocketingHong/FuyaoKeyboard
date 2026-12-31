// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import ZIPFoundation
#if os(macOS)
import RimeKit
#endif

enum BackupZIP {
    static let limit = 256 << 20

    static func validSegment(_ name: String) -> Bool {
        name != "." && name != ".." && name.utf8.count <= 255 && name.contains { !$0.isWhitespace } &&
        name.rangeOfCharacter(from: CharacterSet.controlCharacters.union(.init(charactersIn: "\\/:"))) == nil
    }

    // ZIPFoundation's iterator returns nil for an unreadable or encrypted
    // entry as well as at EOF. Require the full single-disk directory count
    // used by Android before accepting even a valid-looking prefix.
    private static func declaredCount(_ archive: Archive) throws -> Int {
        let maximum = 22 + 65_535
        let tail: Data
        let length: UInt64
        if let bytes = archive.data {
            tail = Data(bytes.suffix(maximum))
            length = UInt64(bytes.count)
        } else {
            let file = try FileHandle(forReadingFrom: archive.url)
            defer { try? file.close() }
            length = try file.seekToEnd()
            let count = Int(min(length, UInt64(maximum)))
            try file.seek(toOffset: length - UInt64(count))
            tail = try file.read(upToCount: count) ?? Data()
            guard tail.count == count else { throw TransferError.invalid }
        }
        guard tail.count >= 22 else { throw TransferError.invalid }
        func u16(_ at: Int) -> Int { Int(tail[at]) | Int(tail[at + 1]) << 8 }
        func u32(_ at: Int) -> UInt64 { UInt64(u16(at)) | UInt64(u16(at + 2)) << 16 }
        for offset in stride(from: tail.count - 22, through: 0, by: -1)
            where u32(offset) == 0x06054b50 && offset + 22 + u16(offset + 20) == tail.count {
            let count = u16(offset + 10)
            guard u32(offset + 4) == 0, count != 65_535, u16(offset + 8) == count,
                  u32(offset + 12) + u32(offset + 16) == length - UInt64(tail.count - offset)
            else { throw TransferError.invalid }
            return count
        }
        throw TransferError.invalid
    }

    static func entries(_ archive: Archive, rime: Bool, bytesLimit: UInt64? = nil, entryLimit: Int? = nil) throws -> [String: Entry] {
        var paths = Set<String>()
        var files = [String: Entry]()
        var remaining: UInt64 = bytesLimit ?? (rime ? UInt64(limit) : 0xffff_fffe)
        for entry in archive {
            guard paths.count < (entryLimit ?? (rime ? 4096 : 65_533)), entry.uncompressedSize <= remaining else {
                throw TransferError.tooLarge
            }
            remaining -= entry.uncompressedSize
            var path = entry.path
            if entry.type == .directory && path.hasSuffix("/") { path.removeLast() }
            let parts = path.components(separatedBy: "/")
            guard path.utf8.count <= 4096, parts.count <= 128, parts.allSatisfy(validSegment),
                  paths.insert(path.lowercased()).inserted else { throw TransferError.invalid }
            if entry.type == .directory && rime { continue }
            guard entry.type == .file else { throw TransferError.invalid }
            files[path] = entry
        }
        guard try declaredCount(archive) == paths.count else { throw TransferError.invalid }
        let regular = Set(files.keys.map { $0.lowercased() })
        for path in paths {
            for slash in path.indices where path[slash] == "/" {
                guard !regular.contains(String(path[..<slash])) else { throw TransferError.invalid }
            }
        }
        return files
    }

    static func read(_ entry: Entry, in archive: Archive, limit: Int = limit) throws -> Data {
        guard entry.uncompressedSize <= UInt64(limit) else { throw TransferError.tooLarge }
        var data = Data()
        let crc = try archive.extract(entry) { chunk in
            try Task.checkCancellation()
            guard chunk.count <= Int(entry.uncompressedSize) - data.count else { throw TransferError.invalid }
            data.append(chunk)
        }
        guard data.count == entry.uncompressedSize, crc == entry.checksum else { throw TransferError.invalid }
        return data
    }

    static func write(_ files: [String: Data]) throws -> Data {
        guard !files.isEmpty else { throw TransferError.empty }
        guard files.values.reduce(0, { $0 + $1.count }) <= limit else { throw TransferError.tooLarge }
        let archive = try Archive(accessMode: .create)
        for (path, data) in files.sorted(by: { $0.key < $1.key }) {
            try archive.addEntry(with: path, type: .file, uncompressedSize: Int64(data.count),
                                 compressionMethod: .deflate) { position, count in
                try Task.checkCancellation()
                return data.subdata(in: Int(position)..<min(data.count, Int(position) + count))
            }
        }
        guard let result = archive.data, result.count <= limit else { throw TransferError.tooLarge }
        return result
    }
}

struct RimeSnapshots: Sendable {
    static let attachment = "keyboard-learning-v1.bin"
    static let wrapped = "keyboard-backup-v1.bin"
    var files = [String: Data]()
    var learning: LearningPacket?

    static func validDevice(_ name: String) -> Bool {
        BackupZIP.validSegment(name) && !name.hasPrefix(".") && name.lowercased() != "__macosx"
    }

    static func validate(_ bytes: Data, name: String) throws -> Data {
        guard name.wholeMatch(of: /[\p{L}\p{N}_][\p{L}\p{N}_.-]*\.userdb\.txt/) != nil,
              !name.contains(".."), bytes.count <= 32 << 20,
              let text = String(data: bytes, encoding: .utf8) else { throw TransferError.invalid }
        let id = String(name.dropLast(".userdb.txt".count))
        var seen = Set<String>()
        var legacy = false
        for line in text.dropFirst(text.first == "\u{FEFF}" ? 1 : 0).split(whereSeparator: \.isNewline) {
            guard line.unicodeScalars.allSatisfy({ $0 == "\t" || !CharacterSet.controlCharacters.contains($0) }) else {
                throw TransferError.invalid
            }
            guard line.hasPrefix("#@/") else { continue }
            let pair = line.split(separator: "\t", maxSplits: 1, omittingEmptySubsequences: false)
            let key = String(pair[0])
            guard seen.insert(key).inserted else { throw TransferError.invalid }
            let value = pair.count == 2 ? String(pair[1]) : ""
            if key == "#@/db_name" {
                legacy = id == "fuyao_rime" && value == "rime_ice"
                guard value == id || legacy else { throw TransferError.invalid }
            } else if key == "#@/db_type" {
                guard value == "userdb" else { throw TransferError.invalid }
            } else if key.hasPrefix("#@/db_name") || key.hasPrefix("#@/db_type") { throw TransferError.invalid }
        }
        guard seen.contains("#@/db_name"), seen.contains("#@/db_type") else { throw TransferError.invalid }
        if legacy {
            return Data(text.replacingOccurrences(of: "#@/db_name\trime_ice", with: "#@/db_name\tfuyao_rime").utf8)
        }
        return bytes
    }

    // librime writes a flat installation.yaml. Retain the scalar's range so
    // a rename leaves the other fields, comments and line endings intact.
    private static func installation(root: URL) throws -> (file: URL, yaml: String, value: Substring, device: String) {
        let user = root.appending(path: "RimeUser")
        let installation = user.appending(path: "installation.yaml")
        guard FileManager.default.fileExists(atPath: installation.path) else { throw TransferError.empty }
        let flags = try installation.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey])
        guard flags.isRegularFile == true, flags.isSymbolicLink != true else { throw TransferError.invalid }
        let yaml = try String(contentsOf: installation, encoding: .utf8)
        let names = yaml.split(whereSeparator: \.isNewline).compactMap {
            $0.wholeMatch(of: /installation_id[ \t]*:[ \t]*(.*)/)?.1
        }
        guard names.count == 1,
              let value = names[0].wholeMatch(of: /("(?:[^"\\]|\\.)*"|'(?:[^']|'')*'|[^'"].*?)(?:[ \t]+#.*)?[ \t]*/)?.1
        else { throw TransferError.invalid }
        let device: String
        if value.first == "\"" {
            device = try JSONDecoder().decode(String.self, from: Data(value.utf8))
        } else if value.first == "'" {
            device = value.dropFirst().dropLast().replacingOccurrences(of: "''", with: "'")
        } else {
            device = String(value)
        }
        guard validDevice(device) else { throw TransferError.invalid }
        return (installation, yaml, value, device)
    }

    static func installationID(root: URL) throws -> String {
        try installation(root: root).device
    }

    #if os(macOS)
    /// The input method holds the vault lock and has no live Rime sessions.
    /// Only librime updates the database metadata when it writes a snapshot.
    @MainActor static func withDeviceName<T>(_ requested: String?, root: URL, perform: () throws -> T) throws -> T {
        let user = root.appending(path: "RimeUser")
        let sync = user.appending(path: "sync")
        let previous = try installation(root: root)
        let device = requested ?? previous.device
        guard SyncPlan.validRimeDeviceName(device) else { throw TransferError.invalid }
        let rename = !device.utf8.elementsEqual(previous.device.utf8)
        let output = sync.appending(path: device)
        func isDirectory(_ url: URL) throws -> Bool {
            var info = stat()
            if lstat(url.path, &info) != 0 {
                guard errno == ENOENT else { throw TransferError.access }
                return false
            }
            guard info.st_mode & S_IFMT == S_IFDIR else { throw TransferError.invalid }
            return true
        }
        guard try isDirectory(user) else { throw TransferError.invalid }
        let hasSync = try isDirectory(sync)
        if rename {
            let names = hasSync ? try FileManager.default.contentsOfDirectory(atPath: sync.path) : []
            guard previous.device.caseInsensitiveCompare(device) != .orderedSame,
                  !names.contains(where: { $0.caseInsensitiveCompare(device) == .orderedSame }) else {
                throw RimeFolderError.deviceNameConflict
            }
        } else if hasSync {
            _ = try isDirectory(output)
        }
        let engine = RimeEngine.shared
        try engine.reloadInstallation(user: user, device: previous.device)
        guard rename else { return try perform() }
        let quoted = String(decoding: try JSONEncoder().encode(device), as: UTF8.self)
        var yaml = previous.yaml
        yaml.replaceSubrange(previous.value.startIndex..<previous.value.endIndex, with: quoted)
        try Data(yaml.utf8).write(to: previous.file, options: .atomic)
        do {
            try engine.reloadInstallation(user: user, device: device)
            let result = try perform()
            guard try installationID(root: root) == device, try isDirectory(output) else { throw TransferError.conflict }
            return result
        } catch {
            do {
                try Data(previous.yaml.utf8).write(to: previous.file, options: .atomic)
                try engine.reloadInstallation(user: user, device: previous.device)
            } catch {
                engine.stop()
                throw error
            }
            throw error
        }
    }
    #endif

    static func local(root: URL) throws -> Self {
        let user = root.appending(path: "RimeUser")
        let device = try installationID(root: root)
        let folder = user.appending(path: "sync").appending(path: device)
        guard FileManager.default.fileExists(atPath: folder.path) else { throw TransferError.empty }
        guard folder.resolvingSymlinksInPath().path == user.resolvingSymlinksInPath()
            .appending(path: "sync").appending(path: device).path else { throw TransferError.invalid }
        var output = Self()
        var remaining = BackupZIP.limit
        for url in try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil) {
            let name = url.lastPathComponent
            guard !name.hasPrefix("."), name.hasSuffix(".userdb.txt") else { continue }
            let flags = try url.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey])
            guard flags.isRegularFile == true, flags.isSymbolicLink != true,
                  let size = flags.fileSize, size <= min(32 << 20, remaining),
                  output.files.count < 4096 else { throw TransferError.invalid }
            let data = try validate(Data(contentsOf: url), name: name)
            remaining -= data.count
            output.files[device + "/" + name] = data
        }
        guard !output.files.isEmpty else { throw TransferError.empty }
        return output
    }

    func archive(cipher: BackupCipher, encrypt: Bool) throws -> Data {
        guard let device = files.keys.first?.components(separatedBy: "/").first else { throw TransferError.empty }
        var items = files
        if let learning {
            items[device + "/" + Self.attachment] = try cipher.seal(learning.checkpoint(), purpose: Self.attachment)
        }
        let plain = try BackupZIP.write(items)
        return encrypt ? try BackupZIP.write([Self.wrapped: cipher.seal(plain, purpose: Self.wrapped)]) : plain
    }

    static func inspect(_ data: Data, cipher: BackupCipher, encrypted: Bool? = nil) throws -> Self {
        guard data.count <= BackupZIP.limit else { throw TransferError.tooLarge }
        var zip = try Archive(data: data, accessMode: .read)
        var entries = try BackupZIP.entries(zip, rime: true)
        if let wrapped = entries[Self.wrapped] {
            guard entries.count == 1, encrypted != false else { throw TransferError.invalid }
            let plain = try cipher.open(BackupZIP.read(wrapped, in: zip), purpose: Self.wrapped, limit: BackupZIP.limit)
            zip = try Archive(data: plain, accessMode: .read)
            entries = try BackupZIP.entries(zip, rime: true)
        } else if encrypted == true { throw TransferError.invalid }
        var result = Self()
        var attachmentDevice: String?
        for (path, entry) in entries {
            let parts = path.components(separatedBy: "/")
            guard let name = parts.last, !name.hasPrefix("."), parts[0] != "__MACOSX" else { continue }
            let attachment = name.hasPrefix("keyboard-learning-") && name.hasSuffix(".bin")
            guard attachment || name.hasSuffix(".userdb.txt") else { continue }
            guard parts.count == 2, validDevice(parts[0]) else { throw TransferError.invalid }
            if attachment {
                guard name == Self.attachment, result.learning == nil else { throw TransferError.invalid }
                let packet = try cipher.open(BackupZIP.read(entry, in: zip), purpose: Self.attachment)
                result.learning = try JSONDecoder().decode(LearningPacket.self, from: packet)
                try result.learning?.validate()
                attachmentDevice = parts[0]
            } else {
                result.files[path] = try validate(BackupZIP.read(entry, in: zip, limit: 32 << 20), name: name)
            }
        }
        guard !result.files.isEmpty else { throw TransferError.invalid }
        if let device = attachmentDevice, !result.files.keys.contains(where: { $0.hasPrefix(device + "/") }) {
            throw TransferError.invalid
        }
        return result
    }

    /// Imported snapshots stay in a separate namespace. libRime performs the
    /// merge on its next sync. Never overwrite the active userdb or installation.
    func staged() throws -> [String: Data] {
        var result = [String: Data]()
        for (path, data) in files {
            let parts = path.components(separatedBy: "/")
            guard parts.count == 2, Self.validDevice(parts[0]) else { throw TransferError.invalid }
            let device = "import-" + Data(parts[0].utf8).transferDigest
            result["RimeUser/sync/\(device)/\(parts[1])"] = try Self.validate(data, name: parts[1])
        }
        return result
    }
}
