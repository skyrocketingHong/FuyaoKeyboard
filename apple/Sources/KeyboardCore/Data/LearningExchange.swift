// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

struct SyncHead: Codable, Sendable, Equatable {
    let source: String
    let label: String
    var generation: Int64
    let files: [String]
    let count: Int
    let content: String
    var dictionary: String?
    var dictionaryHash: String?
    var origin: String?

    func validate() throws {
        func validHash(_ value: String) -> Bool { value.wholeMatch(of: /[0-9a-f]{64}/) != nil }
        guard source.wholeMatch(of: /[a-f0-9]{32}/) != nil,
              (origin ?? source).wholeMatch(of: /[a-f0-9]{32}/) != nil,
              label.utf16.count <= 48, label.contains(where: { !$0.isWhitespace }),
              label.rangeOfCharacter(from: .controlCharacters) == nil,
              (1...Int64.max / 2).contains(generation), (0...30_000).contains(count),
              (1...7).contains(files.count), Set(files).count == files.count, files.allSatisfy(validHash),
              validHash(content), dictionary == nil && dictionaryHash == nil ||
                validHash(dictionary ?? "") && validHash(dictionaryHash ?? "") else { throw TransferError.invalid }
    }
}

struct SyncIndex: Codable, Sendable {
    static let filename = "fuyao-v1.index"
    static let limit = 128 << 10
    var heads: [SyncHead]
    var version: Int?

    func validate(previous: SyncIndex) throws {
        guard (version ?? 1) == 1, heads.count <= 64, Set(heads.map(\.source)).count == heads.count else {
            throw TransferError.invalid
        }
        for head in heads { try head.validate() }
        for old in previous.heads {
            guard let next = heads.first(where: { $0.source == old.source }),
                  next.generation > old.generation || old == next else { throw TransferError.conflict }
        }
    }

    static func load(_ storage: SyncStorage, cipher: BackupCipher) async throws -> (Self, String?) {
        if case .directory(let folder) = storage {
            var latest = [String: (Int64, String, String)]()
            for filename in try FileManager.default.contentsOfDirectory(atPath: folder.path) {
                guard let match = filename.wholeMatch(of: /fuyao-([a-f0-9]{32})-([1-9][0-9]{0,18})-([a-f0-9]{64})\.head/)
                else { continue }
                guard let generation = Int64(match.2) else { throw TransferError.invalid }
                let source = String(match.1)
                if let current = latest[source] {
                    if current.0 == generation { throw TransferError.conflict }
                    if current.0 > generation { continue }
                }
                latest[source] = (generation, filename, String(match.3))
                guard latest.count <= 64 else { throw TransferError.tooLarge }
            }
            var heads = [SyncHead]()
            for (source, (generation, name, hash)) in latest {
                guard let data = try await storage.read(name, limit: limit)?.data,
                      data.transferDigest == hash else { throw TransferError.conflict }
                let info = try cipher.open(data, purpose: "\(filename)/\(source)/\(generation)", limit: limit)
                let head = try JSONDecoder().decode(SyncHead.self, from: info)
                guard head.source == source, head.generation == generation else { throw TransferError.conflict }
                heads.append(head)
            }
            return (Self(heads: heads), nil)
        }
        guard let value = try await storage.read(filename, limit: limit) else { return (Self(heads: []), nil) }
        let data = try cipher.open(value.data, purpose: filename, limit: limit)
        return (try JSONDecoder().decode(Self.self, from: data), value.tag)
    }

    func announce(_ own: SyncHead, storage: SyncStorage, tag: String?, cipher: BackupCipher) async throws {
        switch storage {
        case .directory(let directory):
            let prefix = "fuyao-\(own.source)-\(own.generation)-"
            let bytes = try cipher.seal(JSONEncoder().encode(own),
                                        purpose: "\(Self.filename)/\(own.source)/\(own.generation)")
            let name = prefix + bytes.transferDigest + ".head"
            guard try FileManager.default.contentsOfDirectory(atPath: directory.path)
                .allSatisfy({ !$0.hasPrefix(prefix) }) else { throw TransferError.conflict }
            try await storage.publish(bytes, name: name)
        case .dav:
            let bytes = try cipher.seal(JSONEncoder().encode(self), purpose: Self.filename)
            guard bytes.count <= Self.limit else { throw TransferError.tooLarge }
            try await storage.publish(bytes, name: Self.filename, tag: tag)
        }
    }
}

struct LearningExchange: Sendable {
    let vault: DataVault
    let storage: SyncStorage
    let cipher: BackupCipher
    let source: String
    let label: String
    let dictionaries: Bool
    let allowed: @Sendable () -> Bool

    private func check() throws {
        try Task.checkCancellation()
        guard allowed() else { throw TransferError.access }
    }

    private func get(_ id: String, limit: Int) async throws -> Data {
        try check()
        guard let data = try await storage.read("fuyao-\(id).bin", limit: limit)?.data,
              data.transferDigest == id else { throw TransferError.invalid }
        return data
    }

    private func publish(_ bytes: Data) async throws -> String {
        try check()
        let id = bytes.transferDigest
        try await storage.publish(bytes, name: "fuyao-\(id).bin")
        return id
    }

    // Android may append up to six receipt-only deltas. Its fingerprint covers
    // the reconstructed, ordered packet, not the concatenation of plaintexts.
    private func download(_ head: SyncHead, budget: inout Int) async throws -> LearningPacket {
        var loaded: LearningPacket?
        var content = Data()
        for id in head.files {
            let sealed = try await get(id, limit: min(budget, (128 << 20) + 2076))
            budget -= sealed.count
            let bytes = try cipher.open(sealed, purpose: "learning/" + head.source)
            let part = try JSONDecoder().decode(LearningPacket.self, from: bytes)
            try part.validate()
            if var base = loaded {
                guard part.terms.isEmpty, part.versions.isEmpty, part.uses == nil, part.ledger.preferences == nil,
                      let first = part.rows.first, let last = base.rows.last, last.key < first.key,
                      base.rows.count + part.rows.count <= 30_000 else { throw TransferError.invalid }
                base.ledger.receipts = base.rows + part.rows
                loaded = base
            } else {
                loaded = part
                content = bytes
            }
        }
        guard var packet = loaded, packet.rows.count == head.count else { throw TransferError.invalid }
        if head.files.count > 1 { content = try packet.checkpoint() }
        guard content.transferDigest == head.content else { throw TransferError.invalid }
        packet.versions = []
        return packet
    }

    func run(previous: SyncIndex) async throws -> SyncIndex {
        try check()
        let (remote, tag) = try await SyncIndex.load(storage, cipher: cipher)
        try remote.validate(previous: previous)
        let old = remote.heads.first { $0.source == source }
        let others = remote.heads.filter { $0.source != source }
        guard others.count < 64 else { throw TransferError.tooLarge }
        var budget = 512 << 20
        var merged = LearningPacket()
        var incoming = [String: Data]()
        for head in others {
            let packet = try await download(head, budget: &budget)
            try merged.merge(packet)
            if dictionaries, let dictionary = head.dictionary {
                let bytes = try await get(dictionary, limit: min(budget, BackupZIP.limit))
                budget -= bytes.count
                let rime = try RimeSnapshots.inspect(bytes, cipher: cipher, encrypted: true)
                guard rime.digest == head.dictionaryHash, rime.learning == nil else { throw TransferError.invalid }
                for (name, data) in try rime.staged() {
                    if let prior = incoming[name], prior != data { throw TransferError.conflict }
                    incoming[name] = data
                }
                guard incoming.count <= 4096, incoming.values.reduce(0, { $0 + $1.count }) <= BackupZIP.limit else {
                    throw TransferError.tooLarge
                }
            }
        }

        try check()
        // Do not expose peer data locally before publication succeeds. A failed
        // ETag check, revoked access or lost connection must leave no partial merge.
        let report = "sync-" + source
        let (state, revision, reportRevision) = try vault.locked {
            var state = try vault.read(LexiconState.name, default: LexiconState())
            try state.merge(merged)
            return (state, try vault.revision(LexiconState.name), try vault.revision(report))
        }
        func ensureCurrent() throws {
            guard try vault.revision(LexiconState.name) == revision,
                  try vault.revision(report) == reportRevision else { throw TransferError.conflict }
        }
        let bytes = try state.packet.checkpoint()
        let fingerprint = bytes.transferDigest
        var files = old?.content == fingerprint ? (old?.files ?? []) : []
        for id in files {
            if try await storage.read("fuyao-\(id).bin", limit: BackupZIP.limit, head: true) == nil {
                files = []
                break
            }
        }
        if files.isEmpty { files = [try await publish(cipher.seal(bytes, purpose: "learning/" + source))] }
        var current = SyncHead(source: source, label: label, generation: old?.generation ?? 0,
            files: files, count: state.packet.rows.count, content: fingerprint, origin: state.source)
        if dictionaries {
            let snapshots = try RimeSnapshots.local(root: vault.root)
            current.dictionaryHash = snapshots.digest
            if let id = old?.dictionary, old?.dictionaryHash == current.dictionaryHash,
               try await storage.read("fuyao-\(id).bin", limit: BackupZIP.limit, head: true) != nil {
                current.dictionary = id
            } else {
                current.dictionary = try await publish(snapshots.archive(cipher: cipher, encrypt: true))
            }
        }
        let changed = old != current
        if changed { current.generation += 1 }
        let result = SyncIndex(heads: others + [current])
        try result.validate(previous: remote)
        try check()
        if changed {
            try vault.locked(write: false, ensureCurrent)
            try await result.announce(current, storage: storage, tag: tag, cipher: cipher)
        }
        try check()
        try vault.locked {
            try ensureCurrent()
            incoming["Personal/" + LexiconState.name] = try vault.encode(state, name: LexiconState.name)
            incoming["Personal/" + report] = try vault.encode(result, name: report)
            try check()
            try vault.replace(incoming)
        }
        return result
    }
}

extension RimeSnapshots {
    var digest: String {
        let names = files.sorted { $0.key < $1.key }.map { name, data in
            let basename = name.components(separatedBy: "/").last ?? ""
            return basename + "/" + data.transferDigest
        }
        return Data(names.joined(separator: "\n").utf8).transferDigest
    }
}
