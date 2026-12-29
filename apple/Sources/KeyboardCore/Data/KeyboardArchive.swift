// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import ZIPFoundation

public enum ArchivePart: String, CaseIterable, Sendable {
    case clipboard = "Clipboard", phrases = "Phrases", dictionaries = "Dictionaries"
    case learning = "Learning", vocabulary = "Vocabulary", associations = "Associations"
}

public struct ArchivePreview: Sendable {
    public internal(set) var counts = [ArchivePart: Int]()
    public internal(set) var skipped = [String]()
    var historyRevision: String?
    var history = [ClipEntry]()
    var phrases = [ClipEntry]()
    var packets = [ArchivePart: LearningPacket]()
    var snapshots = RimeSnapshots()

    func restore(_ parts: Set<ArchivePart>, vault: DataVault) throws {
        guard !parts.isEmpty, parts.isSubset(of: counts.keys) else { throw TransferError.invalid }
        try vault.locked {
            var files = [String: Data]()
            func save<T: Encodable>(_ value: T, name: String) throws {
                files["Personal/" + name] = try vault.encode(value, name: name)
            }
            if parts.contains(.clipboard) {
                let name = ClipStore.name(false)
                guard let historyRevision, try vault.revision(name) == historyRevision else { throw TransferError.conflict }
                try save(history, name: name)
            }
            if parts.contains(.phrases) {
                let name = ClipStore.name(true)
                var local = try vault.read(name, default: [ClipEntry]())
                var seen = Set(local.map(\.text))
                local.append(contentsOf: phrases.filter { seen.insert($0.text).inserted })
                try save(local, name: name)
            }
            if !parts.isDisjoint(with: packets.keys) {
                var state = try vault.read(LexiconState.name, default: LexiconState())
                for part in ArchivePart.allCases where parts.contains(part) {
                    if let packet = packets[part] { try state.merge(packet) }
                }
                try save(state, name: LexiconState.name)
            }
            if parts.contains(.dictionaries) { files.merge(try snapshots.staged()) { _, latest in latest } }
            try Task.checkCancellation()
            try vault.replace(files)
        }
    }

    public func restore(_ parts: Set<ArchivePart>, root: URL) throws {
        try restore(parts, vault: DataVault(root: root))
    }
}

private struct ArchiveManifest: Codable {
    var product = BackupCipher.product
    var format = 1
    let version: String
    var timestamp = Int64(Date.now.timeIntervalSince1970 * 1_000)
    var selected: Set<String>
    var sizes: [String: Int]
    var counts: [String: Int]
    var bundledNpu = false
}

private struct AndroidClip: Codable {
    let id: Int32
    let text: String
    var pinned: Bool?
    var timestamp: Int64?
    var type: String?
    var deleted: Bool?
    var sensitive: Bool?
}

public struct KeyboardArchive: Sendable {
    let vault: DataVault
    let cipher: BackupCipher

    public init(root: URL, password: String) {
        self.init(vault: DataVault(root: root), password: password)
    }
    init(vault: DataVault, password: String) {
        self.vault = vault
        self.cipher = BackupCipher(password: password)
    }

    public func exportRime(encrypt: Bool, includeLearning: Bool) throws -> Data {
        var files = try RimeSnapshots.local(root: vault.root)
        if includeLearning {
            files.learning = try vault.locked { try vault.read(LexiconState.name, default: LexiconState()).packet }
        }
        let data = try files.archive(cipher: cipher, encrypt: encrypt)
        _ = try RimeSnapshots.inspect(data, cipher: cipher, encrypted: encrypt)
        return data
    }

    public func export(_ selected: Set<ArchivePart>) throws -> Data {
        guard !selected.contains(.associations) else { throw TransferError.unsupported }
        var files = [String: Data]()
        let snapshot = try vault.locked { () -> ([ClipEntry], [ClipEntry], LearningPacket?) in
            let history = selected.contains(.clipboard) ? try vault.read(ClipStore.name(false), default: [ClipEntry]()) : []
            let phrases = selected.contains(.phrases) ? try vault.read(ClipStore.name(true), default: [ClipEntry]()) : []
            let packet = selected.isDisjoint(with: [.learning, .vocabulary]) ? nil :
                try vault.read(LexiconState.name, default: LexiconState()).packet
            return (history, phrases, packet)
        }
        func rows<T: Encodable>(_ values: [T], _ part: ArchivePart) throws {
            var arrays = [Data]()
            var current = Data("[".utf8)
            for value in values {
                let json = try JSONEncoder().encode(value)
                guard json.count <= (32 << 20) - 2 else { throw TransferError.tooLarge }
                if current.count > 1 && current.count + json.count + 2 > 8 << 20 {
                    arrays.append(current + [93])
                    current = Data("[".utf8)
                }
                if current.count > 1 { current.append(44) }
                current.append(json)
            }
            if current.count > 1 { arrays.append(current + [93]) }
            for (index, data) in arrays.enumerated() {
                let key = part.rawValue + (arrays.count == 1 ? "/data" : "/rows-\(index)")
                files[key] = try cipher.seal(data, purpose: arrays.count == 1 ? part.rawValue : key)
            }
        }
        guard snapshot.0.count <= Int32.max else { throw TransferError.tooLarge }
        try rows(snapshot.0.enumerated().map { index, item in
            AndroidClip(id: Int32(index + 1), text: item.text, pinned: item.pinned, timestamp: item.timestamp,
                        type: "text/plain", sensitive: item.sensitive)
        }, .clipboard)
        try rows(snapshot.1.map(\.text), .phrases)
        if selected.contains(.dictionaries) {
            for (path, data) in try RimeSnapshots.local(root: vault.root).files {
                guard let name = path.split(separator: "/").last else { throw TransferError.invalid }
                files["Dictionaries/" + name] = data
            }
        }
        if let packet = snapshot.2 {
            if selected.contains(.learning), !packet.rows.isEmpty || packet.ledger.preferences != nil {
                var events = packet
                events.terms = [:]
                events.uses = nil
                files["Learning/data"] = try cipher.seal(events.checkpoint(), purpose: "Learning")
            }
            if selected.contains(.vocabulary), !packet.terms.isEmpty || packet.ledger.preferences != nil {
                var words = packet
                words.ledger.receipts = nil
                words.ledger.preferences?.legacy = nil
                files["Vocabulary/data"] = try cipher.seal(words.checkpoint(), purpose: "Vocabulary")
            }
        }
        guard !files.isEmpty else { throw TransferError.empty }
        let parts = Dictionary(grouping: files.keys) { $0.components(separatedBy: "/")[0] }
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "Apple"
        let manifest = ArchiveManifest(version: version, selected: Set(selected.map(\.rawValue)),
            sizes: parts.mapValues { names in names.reduce(0) { $0 + (files[$1]?.count ?? 0) } },
            counts: parts.mapValues(\.count))
        files["manifest.json"] = try JSONEncoder().encode(manifest)
        let plain = try BackupZIP.write(files)
        let data = try cipher.seal(plain, purpose: BackupCipher.product)
        guard try cipher.open(data, purpose: BackupCipher.product, limit: BackupZIP.limit) == plain else {
            throw TransferError.invalid
        }
        return BackupCipher.magic + data
    }

    public func inspect(_ file: URL) throws -> ArchivePreview {
        let flags = try file.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey])
        guard flags.isRegularFile == true, let length = flags.fileSize else { throw TransferError.invalid }
        if file.pathExtension.lowercased() == "fuyaokeyboardbackup" {
            guard length <= BackupZIP.limit else { throw TransferError.tooLarge }
            let rime = try RimeSnapshots.inspect(Data(contentsOf: file), cipher: cipher)
            var result = ArchivePreview(counts: [.dictionaries: rime.files.count], snapshots: rime)
            if let packet = rime.learning {
                result.counts[.learning] = packet.rows.count + packet.terms.count
                result.packets[.learning] = packet
            }
            return result
        }
        let root = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: false,
                                                attributes: [.posixPermissions: 0o700])
        defer { try? FileManager.default.removeItem(at: root) }
        let zip = root.appending(path: "payload.zip")
        try cipher.openArchive(file, into: zip)
        return try inspect(Archive(url: zip, accessMode: .read))
    }

    private func inspect(_ archive: Archive) throws -> ArchivePreview {
        var entries = try BackupZIP.entries(archive, rime: false)
        guard let index = entries.removeValue(forKey: "manifest.json"), !entries.isEmpty else { throw TransferError.invalid }
        let decoder = JSONDecoder()
        let manifest = try decoder.decode(ArchiveManifest.self, from: BackupZIP.read(index, in: archive, limit: 65_536))
        guard entries.keys.allSatisfy({ $0.contains("/") }) else { throw TransferError.invalid }
        let parts = Dictionary(grouping: entries.keys) { $0.components(separatedBy: "/")[0] }
        let sizes = parts.mapValues { names in names.reduce(0) { $0 + Int(entries[$1]?.uncompressedSize ?? 0) } }
        guard manifest.product == BackupCipher.product, manifest.format == 1,
              manifest.selected.isSuperset(of: parts.keys), manifest.sizes == sizes,
              manifest.counts == parts.mapValues(\.count) else { throw TransferError.invalid }
        var result = ArchivePreview()
        var remaining = BackupZIP.limit
        for (name, paths) in parts {
            try Task.checkCancellation()
            guard let part = ArchivePart(rawValue: name) else { result.skipped.append(name); continue }
            guard let size = sizes[name], size <= remaining else { throw TransferError.tooLarge }
            remaining -= size
            func read(_ path: String, limit: Int = BackupZIP.limit) throws -> Data {
                guard let entry = entries[path] else { throw TransferError.invalid }
                return try BackupZIP.read(entry, in: archive, limit: limit)
            }
            switch part {
            case .clipboard, .phrases:
                var ids = Set<Int32>()
                for i in paths.indices {
                    let single = paths == ["\(name)/data"]
                    let path = single ? paths[0] : "\(name)/rows-\(i)"
                    let bytes = try cipher.open(read(path), purpose: single ? name : path, limit: 32 << 20)
                    if part == .clipboard {
                        let rows = try decoder.decode([AndroidClip].self, from: bytes)
                        guard !rows.isEmpty else { throw TransferError.invalid }
                        for row in rows {
                            guard row.id > 0, ids.insert(row.id).inserted, row.deleted != true else { throw TransferError.invalid }
                            try ClipStore.validate(row.text)
                            result.history.append(ClipEntry(text: row.text, sensitive: row.sensitive == true,
                                pinned: row.pinned == true, timestamp: row.timestamp ?? 0))
                        }
                    } else {
                        for text in try decoder.decode([String].self, from: bytes) {
                            try ClipStore.validate(text)
                            guard !ClipEntry.isSensitive(text) else { throw TransferError.sensitive }
                            result.phrases.append(ClipEntry(text: text, phrase: true))
                        }
                    }
                }
                if part == .clipboard {
                    result.history.sort { $0.timestamp > $1.timestamp }
                    result.historyRevision = try vault.locked { try vault.revision(ClipStore.name(false)) }
                }
                result.counts[part] = part == .clipboard ? result.history.count : result.phrases.count
            case .dictionaries:
                for path in paths {
                    let basename = String(path.dropFirst(name.count + 1))
                    let bytes = try read(path, limit: 32 << 20)
                    let data = try RimeSnapshots.validate(bytes, name: basename)
                    result.snapshots.files["fkb-\(data.transferDigest)/\(basename)"] = data
                }
                result.counts[part] = paths.count
            case .learning, .vocabulary, .associations:
                guard paths == ["\(name)/data"] else { throw TransferError.invalid }
                let bytes = try cipher.open(read(paths[0]), purpose: name)
                let packet = try decoder.decode(LearningPacket.self, from: bytes)
                try packet.validate()
                guard packet.versions.isEmpty, part != .learning || packet.terms.isEmpty,
                      part != .vocabulary || packet.rows.isEmpty else { throw TransferError.invalid }
                result.packets[part] = packet
                result.counts[part] = packet.rows.count + packet.terms.count
            }
        }
        return result
    }
}
