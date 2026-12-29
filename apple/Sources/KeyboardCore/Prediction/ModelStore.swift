import CoreML
import CryptoKit
import Foundation
import ZIPFoundation

public enum ModelFailure: Error, Sendable {
    case invalidPackage, noModel, unsupported, invalidOutput, unavailable, timeout, lowMemory
}

public actor ModelStore {
    public static let shared = ModelStore(root: KeyboardStorage.sharedRoot.appending(path: "Models"))
    let root: URL
    private var runtime: FormatFour?
    private static let networks = ["Decoder", "Joint", "Future"]
    private struct Receipt: Codable {
        let active: UUID
        let previous: UUID?
    }
    private struct Manifest: Codable {
        let format: Int
        let language: String
        let window: Int
        let files: [String: String]
    }
    init(root: URL) { self.root = root }
    private var marker: URL { root.appending(path: "active.json") }
    private var receipt: Receipt? {
        guard let data = try? Data(contentsOf: marker) else { return nil }
        return try? JSONDecoder().decode(Receipt.self, from: data)
    }
    public var installed: Bool { receipt != nil }
    public var canRollBack: Bool { receipt?.previous != nil }
    public func unload() { runtime = nil }

    public func install(from zip: URL) throws {
        let fm = FileManager.default
        let id = UUID()
        let folder = root.appending(path: id.uuidString)
        try fm.createDirectory(at: folder, withIntermediateDirectories: true)
        var activated = false
        defer { if !activated { try? fm.removeItem(at: folder) } }
        let archive = try Archive(url: zip, accessMode: .read)
        var allowed = Set(["manifest.json", "vocabulary.json", "costs.json", "syllables.json"])
        for network in Self.networks {
            for part in ["Manifest.json", "Data/com.apple.CoreML/model.mlmodel", "Data/com.apple.CoreML/weights/weight.bin"] {
                allowed.insert("\(network).mlpackage/\(part)")
            }
        }
        var digests = [String: String]()
        var remaining = 128 << 20
        for item in archive {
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
        let manifest = try JSONDecoder().decode(Manifest.self, from: Data(contentsOf: folder.appending(path: "manifest.json")))
        guard allowed.isEmpty, manifest.format == 4, manifest.language == "zh-Hans",
              manifest.window == 64, manifest.files == digests else { throw ModelFailure.invalidPackage }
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
        let engine = try FormatFour(folder: root.appending(path: id.uuidString))
        let words = [Candidate(index: 0, text: "你好"), Candidate(index: 1, text: "你")]
        _ = try engine.infer(context: "今天", code: "nihao", words: words)
        _ = try engine.infer(context: "今天", code: "", words: [])
        try Task.checkCancellation()
        try JSONEncoder().encode(Receipt(active: id, previous: previous)).write(to: marker, options: .atomic)
    }

    public func rollBack() throws {
        guard let current = receipt, let prior = current.previous else { throw ModelFailure.noModel }
        try activate(prior, previous: current.active)
    }

    func predict(context: String, code: String, words: [Candidate]) throws -> [Candidate] {
        try Task.checkCancellation()
        guard let current = receipt else {
            unload()
            throw ModelFailure.noModel
        }
        let path = root.appending(path: current.active.uuidString)
        if runtime?.folder != path {
            unload()
            runtime = try FormatFour(folder: path)
        }
        guard let runtime else { throw ModelFailure.noModel }
        do {
            return try autoreleasepool { try runtime.infer(context: context, code: code, words: words) }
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
