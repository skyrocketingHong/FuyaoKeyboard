import CoreML
import CryptoKit
import Foundation
import ZIPFoundation

public enum ModelFailure: Error, Sendable {
    case invalidPackage, noModel, unsupported, invalidOutput, unavailable, timeout, lowMemory
}

public struct LocalModelInfo: Sendable {
    public let format: Int
    public let modelVersion: String?
    public let checkpoint: String?
    public let bytes: Int64
}

public actor ModelStore {
    public static let shared = ModelStore(root: KeyboardStorage.sharedRoot.appending(path: "Models"))
    let root: URL
    private var runtime: KeyboardModel?
    private let knowledge: KnowledgeStore
    private var mappedVersion: UUID?
    public var knowledgeVersion: Int? { knowledge.version }
    public var canRollBackKnowledge: Bool { knowledge.canRollBack }

    public func rollBackKnowledge() throws {
        try knowledge.rollBack()
        unload()
    }
    private var owner: UUID?
    private static let networks = ["Decoder", "Joint", "Future"]
    private struct Receipt: Codable {
        let active: UUID
        let previous: UUID?
        let paths: Bool?
        let lattice: Bool?
    }
    init(root: URL, publisher: String = KnowledgeStore.publisher) {
        self.root = root
        knowledge = KnowledgeStore(root: root, trusted: publisher)
    }
    private var marker: URL { root.appending(path: "active.json") }
    private var receipt: Receipt? {
        guard let data = try? Data(contentsOf: marker) else { return nil }
        return try? JSONDecoder().decode(Receipt.self, from: data)
    }
    private var activeDirectory: URL? {
        guard let receipt else { return nil }
        let folder = root.appending(path: receipt.active.uuidString)
        var required = ["manifest.json", "vocabulary.json", "costs.json", "syllables.json"] +
            Self.networks.map { $0 + ".mlmodelc" }
        if receipt.paths == true { required.append(PinyinGraph.file) }
        if receipt.lattice == true { required.append(SearchWeights.file) }
        guard required.allSatisfy({ FileManager.default.fileExists(atPath: folder.appending(path: $0).path) })
        else { return nil }
        return folder
    }

    public var installed: Bool { activeDirectory != nil }

    public var information: LocalModelInfo? {
        guard let folder = activeDirectory,
              let data = try? Data(contentsOf: folder.appending(path: "manifest.json")),
              let manifest = try? JSONDecoder().decode(KeyboardModelManifest.self, from: data),
              let contents = FileManager.default.enumerator(at: folder, includingPropertiesForKeys: [.fileSizeKey, .isRegularFileKey])
        else { return nil }
        var bytes: Int64 = 0
        for case let url as URL in contents {
            guard let values = try? url.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey]) else { return nil }
            if values.isRegularFile == true { bytes += Int64(values.fileSize ?? 0) }
        }
        let metadata = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        let report = metadata?["verification"] as? [String: Any]
        let id = (report?["checkpoint"] as? String)?.wholeMatch(of: /[a-f0-9]{64}/)?.output
        return LocalModelInfo(format: manifest.format, modelVersion: manifest.modelVersion,
                              checkpoint: id.map { String($0.prefix(12)) }, bytes: bytes)
    }
    public var canRollBack: Bool { receipt?.previous != nil }
    public func unload() {
        owner = nil
        mappedVersion = nil
        runtime = nil
    }

    func endSession(_ id: UUID) {
        guard owner == id else { return }
        runtime?.reset()
        owner = nil
    }

    public func install(from zip: URL) throws {
        let fm = FileManager.default
        let id = UUID()
        let folder = root.appending(path: id.uuidString)
        try fm.createDirectory(at: folder, withIntermediateDirectories: true)
        var activated = false
        defer { if !activated { try? fm.removeItem(at: folder) } }
        let size = try zip.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey])
        guard size.isRegularFile == true, let bytes = size.fileSize, (1...(160 << 20)).contains(bytes)
        else { throw ModelFailure.invalidPackage }
        let archive = try Archive(url: zip, accessMode: .read)
        let entries = try BackupZIP.entries(archive, rime: false, bytesLimit: 160 << 20, entryLimit: 15)
        if entries["lexicon.bin"] != nil {
            try knowledge.install(zip)
            unload()
            return
        }
        guard let marker = entries["manifest.json"],
              let manifest = try? JSONDecoder().decode(KeyboardModelManifest.self, from: BackupZIP.read(marker, in: archive, limit: 1 << 20))
        else { throw ModelFailure.invalidPackage }
        let implementation = try manifest.implementation()
        var allowed = Set(["manifest.json", "vocabulary.json", "costs.json", "syllables.json"])
        for network in Self.networks {
            for part in ["Manifest.json", "Data/com.apple.CoreML/model.mlmodel", "Data/com.apple.CoreML/weights/weight.bin"] {
                allowed.insert("\(network).mlpackage/\(part)")
            }
        }
        if implementation != .legacy {
            guard let paths = entries[PinyinGraph.file], (1...UInt64(PinyinGraph.limit)).contains(paths.uncompressedSize)
            else { throw ModelFailure.invalidPackage }
            allowed.insert(PinyinGraph.file)
        }
        if implementation == .v61 {
            guard entries[SearchWeights.file]?.uncompressedSize == UInt64(SearchWeights.bytes)
            else { throw ModelFailure.invalidPackage }
            allowed.insert(SearchWeights.file)
        }
        guard Set(entries.keys) == allowed else { throw ModelFailure.invalidPackage }
        var digests = [String: String]()
        var remaining = (implementation == .v61 ? 160 : 128) << 20
        for item in entries.values {
            let path = item.path
            guard item.type == .file, allowed.remove(path) != nil,
                  item.uncompressedSize <= remaining,
                  !path.hasSuffix(".json") || item.uncompressedSize <= 1 << 20 else {
                throw ModelFailure.invalidPackage
            }
            let file = folder.appending(path: path)
            try fm.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
            guard fm.createFile(atPath: file.path, contents: nil) else { throw ModelFailure.invalidPackage }
            let stream = try FileHandle(forWritingTo: file)
            defer { try? stream.close() }
            var hash = SHA256()
            var bytes = Int(item.uncompressedSize)
            remaining -= bytes
            let crc = try archive.extract(item, bufferSize: 65536) { chunk in
                try Task.checkCancellation()
                guard chunk.count <= bytes else { throw ModelFailure.invalidPackage }
                bytes -= chunk.count
                try stream.write(contentsOf: chunk)
                hash.update(data: chunk)
            }
            guard crc == item.checksum, bytes == 0 else { throw ModelFailure.invalidPackage }
            if path != "manifest.json" {
                digests[path] = hash.finalize().map { String(format: "%02x", $0) }.joined()
            }
        }
        guard allowed.isEmpty, manifest.files == digests else { throw ModelFailure.invalidPackage }
        for name in Self.networks {
            try Task.checkCancellation()
            let source = folder.appending(path: "\(name).mlpackage")
            let compiled = try MLModel.compileModel(at: source)
            try fm.moveItem(at: compiled, to: folder.appending(path: "\(name).mlmodelc"))
            try fm.removeItem(at: source)
        }
        let before = receipt
        try activate(id, previous: before?.active)
        activated = true
        if let old = before?.previous, old != before?.active {
            try? fm.removeItem(at: root.appending(path: old.uuidString))
        }
    }

    private func activate(_ id: UUID, previous: UUID?) throws {
        unload()
        let engine = try KeyboardModel(folder: root.appending(path: id.uuidString))
        let words = [Candidate(index: 0, text: "你好"), Candidate(index: 1, text: "你")]
        _ = try engine.rank(context: "今天", code: "nihao", words: words, fullPinyin: true)
        _ = try engine.predict(context: "今天")
        try Task.checkCancellation()
        let next = Receipt(active: id, previous: previous, paths: engine.hasPaths, lattice: engine.hasLattice)
        try JSONEncoder().encode(next).write(to: marker, options: .atomic)
    }

    public func rollBack() throws {
        guard let current = receipt, let prior = current.previous else { throw ModelFailure.noModel }
        try activate(prior, previous: current.active)
    }

    func predict(context: String, code: String, words: [Candidate], fullPinyin: Bool = false,
                 session: UUID? = nil, schema: String = "") throws -> [Candidate] {
        try Task.checkCancellation()
        guard let current = receipt else {
            unload()
            throw ModelFailure.noModel
        }
        let path = root.appending(path: current.active.uuidString)
        let active = current.lattice == true ? knowledge.current : nil
        if runtime?.folder != path || mappedVersion != active {
            unload()
            // Corruption or a concurrent resource switch must not take down
            // the legacy package or make an unverified lexicon visible.
            let symbols = active.flatMap { try? knowledge.load($0) }
            runtime = try KeyboardModel(folder: path, knowledge: symbols)
            mappedVersion = active
        }
        guard let runtime else { throw ModelFailure.noModel }
        if owner != session { runtime.reset() }
        owner = session
        defer { if session == nil { runtime.reset() } }
        do {
            return try autoreleasepool {
                if words.isEmpty { return code.isEmpty ? try runtime.predict(context: context) : [] }
                return try runtime.rank(context: context, code: code, words: words, fullPinyin: fullPinyin, schema: schema)
            }
        } catch ModelFailure.lowMemory {
            unload()
            throw ModelFailure.lowMemory
        }
    }
}

extension ModelStore {
    public func benchmark() throws -> (cold: Double, median: Double, p95: Double) {
        unload()
        defer { unload() }
        let terms = ["你好", "你", "拟", "泥"].enumerated().map { Candidate(index: $0, text: $1) }
        var durations = [Double]()
        for _ in 0...20 {
            try Task.checkCancellation()
            let start = ContinuousClock.now
            _ = try predict(context: "今天", code: "nihao", words: terms)
            let elapsed = start.duration(to: .now).components
            durations.append(Double(elapsed.seconds) * 1_000 + Double(elapsed.attoseconds) / 1e15)
        }
        let cold = durations.removeFirst()
        durations.sort()
        return (cold, durations[9], durations[18])
    }
}
