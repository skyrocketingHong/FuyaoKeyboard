// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import Security
import ZIPFoundation

/// Only the signed symbol index is mapped. Trie terminals reference byte offsets
/// and decode a word only when that terminal is visited.
struct KnowledgeLexicon {
    static let limit = 4 << 20
    private let bytes: Data
    let version: Int
    let count: Int

    static func literal(_ byte: UInt8) -> Bool {
        (97...122).contains(byte) || (65...90).contains(byte) || (48...57).contains(byte) ||
            ".+-#_".utf8.contains(byte)
    }

    static func mixed(_ code: String) -> Bool {
        (2...128).contains(code.utf8.count) && code.utf8.allSatisfy(literal) &&
            code.utf8.contains { (65...90).contains($0) || (97...122).contains($0) } &&
            code.utf8.contains { !(97...122).contains($0) }
    }

    init(bytes: Data) throws {
        guard (24...Self.limit).contains(bytes.count), bytes.startIndex == 0,
              bytes.starts(with: "FYKNOW02".utf8) else { throw ModelFailure.invalidPackage }
        self.bytes = bytes
        version = Int(bytes.little32(8))
        count = Int(bytes.little32(12))
        let header = 16 + (count + 1) * 4
        guard (1...Int(Int32.max)).contains(version), (1...20_000).contains(count),
              header <= bytes.count, offset(0) == header, offset(count) == bytes.count
        else { throw ModelFailure.invalidPackage }
        var previous = ""
        for i in 0..<count {
            if i.isMultiple(of: 128) { try Task.checkCancellation() }
            let start = offset(i), end = offset(i + 1)
            guard start >= header, end <= bytes.count, end >= start + 24 else { throw ModelFailure.invalidPackage }
            let textSize = bytes.little16(start), readingSize = bytes.little16(start + 2)
            guard (1...96).contains(textSize), (1...223).contains(readingSize),
                  end == start + 24 + textSize + readingSize, (1...1_000_000).contains(bytes.little32(start + 4)),
                  (1...5).contains(bytes[start + 8]), [1, 3].contains(bytes[start + 9]),
                  bytes.little16(start + 10) <= 1000,
                  bytes.little32(start + 12) <= bytes.little32(start + 16),
                  bytes.little32(start + 16) <= Int32.max, bytes.little32(start + 20) != 0
            else { throw ModelFailure.invalidPackage }
            let word = word(at: start), reading = reading(at: start)
            let parts = reading.split(separator: " ", omittingEmptySubsequences: false)
            guard (1...32).contains(parts.count), parts.count == word.unicodeScalars.count
            else { throw ModelFailure.invalidPackage }
            for (letter, sound) in zip(word.unicodeScalars, parts) {
                if (0x3400...0x9fff).contains(letter.value) {
                    guard (1...6).contains(sound.utf8.count), sound.utf8.allSatisfy({ (97...122).contains($0) })
                    else { throw ModelFailure.invalidPackage }
                } else {
                    guard letter.isASCII, Self.literal(UInt8(letter.value)), sound == String(letter).lowercased()
                    else { throw ModelFailure.invalidPackage }
                }
            }
            let key = parts.joined() + "\0" + word + "\0" + reading
            guard previous < key else { throw ModelFailure.invalidPackage }
            previous = key
        }
    }

    private func offset(_ index: Int) -> Int { Int(bytes.little32(16 + index * 4)) }

    func word(at start: Int) -> String {
        let pos = start + 24
        return String(decoding: bytes[pos..<(pos + bytes.little16(start))], as: UTF8.self)
    }

    private func reading(at start: Int) -> String {
        let pos = start + 24 + bytes.little16(start)
        return String(decoding: bytes[pos..<(pos + bytes.little16(start + 2))], as: UTF8.self)
    }

    func visit(today: Int = Int(Date.now.timeIntervalSince1970 / 86_400),
               _ add: (String, Int, Int) -> Void) {
        for index in 0..<count {
            let start = offset(index)
            let base = Int(bytes.little32(start + 4))
            let age = max(0, today - Int(bytes.little32(start + 16)))
            let heat = Double(bytes.little16(start + 10)) / 1000
            let bonus = bytes[start + 8] == 2 ? Int(Double(base) * 0.25 * heat * pow(0.5, Double(age) / 14)) : 0
            add(reading(at: start), min(1_000_000, base + bonus), start)
        }
    }
}

private extension Data {
    func little16(_ position: Int) -> Int {
        Int(self[position]) | Int(self[position + 1]) << 8
    }

    func little32(_ position: Int) -> UInt32 {
        withUnsafeBytes { UInt32(littleEndian: $0.loadUnaligned(fromByteOffset: position, as: UInt32.self)) }
    }
}

/// Only the management app publishes files. Extensions map the immutable version
/// addressed by a single atomically replaced pointer.
struct KnowledgeStore {
    private struct Manifest: Decodable {
        let format: Int
        let language: String
        let version: Int
        let bytes: Int
        let sha256: String
        let entries: Int
    }

    private struct Receipt: Codable {
        let current: UUID
        let previous: UUID?
        let version: Int
        let highest: Int
    }

    static let publisher = "7afc430af8894b40c862d20c4dc3cc66d60d8f447813235d2be8d15f72235690"
    private static let limits = ["manifest.json": 65_536, "manifest.sig": 1024, "publisher.der": 1024,
                                 "lexicon.bin": KnowledgeLexicon.limit]
    private let root: URL
    private let trusted: String

    init(root: URL, trusted: String = Self.publisher) {
        self.root = root.appending(path: "Knowledge")
        self.trusted = trusted
    }

    private var pointer: URL { root.appending(path: "active.json") }
    private func receipt() throws -> Receipt? {
        guard FileManager.default.fileExists(atPath: pointer.path) else { return nil }
        let file = try pointer.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey])
        guard file.isRegularFile == true, file.isSymbolicLink == false,
              (file.fileSize ?? Int.max) <= 1024 else { throw ModelFailure.invalidPackage }
        let record = try JSONDecoder().decode(Receipt.self, from: Data(contentsOf: pointer))
        guard record.version > 0, record.highest >= record.version, record.previous != record.current
        else { throw ModelFailure.invalidPackage }
        return record
    }

    var current: UUID? { try? receipt()?.current }
    var version: Int? { try? receipt()?.version }
    var canRollBack: Bool { (try? receipt()?.previous) != nil }

    private func checked(_ id: UUID) throws -> KnowledgeLexicon {
        let directory = root.appending(path: id.uuidString)
        guard try directory.resourceValues(forKeys: [.isSymbolicLinkKey]).isSymbolicLink == false
        else { throw ModelFailure.invalidPackage }
        func read(_ name: String) throws -> Data {
            let url = directory.appending(path: name)
            let attributes = try url.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey])
            guard attributes.isRegularFile == true, attributes.isSymbolicLink == false,
                  let limit = Self.limits[name], (1...limit).contains(attributes.fileSize ?? 0) else {
                throw ModelFailure.invalidPackage
            }
            return try Data(contentsOf: url, options: name == "lexicon.bin" ? .alwaysMapped : [])
        }
        let publisher = try read("publisher.der")
        let message = try read("manifest.json"), signature = try read("manifest.sig")
        let attrs = [kSecAttrKeyClass: kSecAttrKeyClassPublic, kSecAttrKeyType: kSecAttrKeyTypeRSA]
        guard publisher.transferDigest == trusted,
              let key = SecKeyCreateWithData(publisher as CFData, attrs as CFDictionary, nil),
              SecKeyGetBlockSize(key) >= 256,
              SecKeyVerifySignature(key, .rsaSignatureMessagePKCS1v15SHA256,
                                    message as CFData, signature as CFData, nil) else {
            throw ModelFailure.invalidPackage
        }
        let manifest = try JSONDecoder().decode(Manifest.self, from: message)
        let data = try read("lexicon.bin")
        guard manifest.format == 2, manifest.language == "zh-Hans", manifest.bytes == data.count,
              manifest.sha256 == data.transferDigest else { throw ModelFailure.invalidPackage }
        let result = try KnowledgeLexicon(bytes: data)
        guard manifest.version == result.version, manifest.entries == result.count else { throw ModelFailure.invalidPackage }
        return result
    }

    func load(_ id: UUID) throws -> KnowledgeLexicon {
        let lexicon = try checked(id)
        guard let info = try receipt(), info.current == id, info.version == lexicon.version else {
            throw ModelFailure.invalidPackage
        }
        return lexicon
    }

    func install(_ url: URL) throws {
        let fm = FileManager.default
        let source = try url.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey])
        guard source.isRegularFile == true, (1...(5 << 20)).contains(source.fileSize ?? 0)
        else { throw ModelFailure.invalidPackage }
        let archive = try Archive(url: url, accessMode: .read)
        let files = try BackupZIP.entries(archive, rime: false, bytesLimit: 5 << 20, entryLimit: Self.limits.count)
        guard Set(files.keys) == Set(Self.limits.keys) else { throw ModelFailure.invalidPackage }
        let id = UUID()
        let folder = root.appending(path: id.uuidString)
        try fm.createDirectory(at: folder, withIntermediateDirectories: true)
        var activated = false
        defer { if !activated { try? fm.removeItem(at: folder) } }
        for (name, limit) in Self.limits {
            guard let file = files[name] else { throw ModelFailure.invalidPackage }
            let contents = try BackupZIP.read(file, in: archive, limit: limit)
            try contents.write(to: folder.appending(path: name), options: .withoutOverwriting)
        }
        let lexicon = try checked(id)
        let before = try receipt()
        guard lexicon.version > (before?.highest ?? 0) else { throw ModelFailure.invalidPackage }
        try Task.checkCancellation()
        let record = Receipt(current: id, previous: before?.current, version: lexicon.version, highest: lexicon.version)
        try JSONEncoder().encode(record).write(to: pointer, options: .atomic)
        activated = true
        if let old = before?.previous { try? fm.removeItem(at: root.appending(path: old.uuidString)) }
    }

    func rollBack() throws {
        guard let record = try receipt(), let old = record.previous else { throw ModelFailure.noModel }
        let prior = try checked(old)
        guard prior.version <= record.highest else { throw ModelFailure.invalidPackage }
        let next = Receipt(current: old, previous: record.current, version: prior.version, highest: record.highest)
        try JSONEncoder().encode(next).write(to: pointer, options: .atomic)
    }
}
