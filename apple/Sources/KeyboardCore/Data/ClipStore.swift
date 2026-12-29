// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import NaturalLanguage

public struct ClipEntry: Codable, Identifiable, Hashable, Sendable {
    public let id: String
    public fileprivate(set) var text: String
    public fileprivate(set) var pinned: Bool
    public fileprivate(set) var sensitive: Bool
    public let phrase: Bool
    var timestamp: Int64

    public var masked: String { sensitive ? "••••••" : text }

    init(text: String, sensitive: Bool = false, pinned: Bool = false, phrase: Bool = false,
         timestamp: Int64 = Int64(Date.now.timeIntervalSince1970 * 1_000)) {
        self.id = UUID().uuidString
        self.text = text
        self.pinned = pinned
        self.sensitive = sensitive || Self.isSensitive(text)
        self.phrase = phrase
        self.timestamp = timestamp
    }

    static func isSensitive(_ text: String) -> Bool {
        text.firstMatch(of: /(?i)验证码|动态码|密码|口令|密钥|one[- ]time|pass(word|code)|\b(otp|pin|token|secret)\b|^\s*[0-9]{4,8}\s*$/) != nil
    }

    /// URLs, addresses and numbers stay intact. Every other token is a complete
    /// grapheme or a local NaturalLanguage word, never a partial UTF-16 range.
    private var ranges: [Range<String.Index>] {
        guard !sensitive else { return [] }
        let tokenizer = NLTokenizer(unit: .word)
        tokenizer.string = text
        var result: [Range<String.Index>] = []
        var cursor = text.startIndex
        func finishGap(until end: String.Index) {
            while cursor < end {
                let next = text.index(after: cursor)
                if !text[cursor].isWhitespace { result.append(cursor..<next) }
                cursor = next
            }
        }
        func fill(until end: String.Index) {
            if cursor < end {
                tokenizer.enumerateTokens(in: cursor..<end) { range, _ in
                    guard range.lowerBound >= cursor, range.upperBound <= end else { return true }
                    finishGap(until: range.lowerBound)
                    result.append(range)
                    cursor = range.upperBound
                    return true
                }
                finishGap(until: end)
            }
        }
        let pattern = /(?i)https?:\/\/[^\s，。！？、]+|[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,}|\d+(?:[.-]\d+)*/
        while let match = text[cursor...].firstMatch(of: pattern) {
            fill(until: match.range.lowerBound)
            result.append(match.range)
            cursor = match.range.upperBound
        }
        fill(until: text.endIndex)
        return result
    }

    /// Immutable snapshot so selection changes never need a second tokenizer pass.
    public struct Segments: RandomAccessCollection, Sendable {
        fileprivate let text: String
        fileprivate let ranges: [Range<String.Index>]

        public var startIndex: Int { ranges.startIndex }
        public var endIndex: Int { ranges.endIndex }
        public subscript(position: Int) -> Substring { text[ranges[position]] }

        public func joined(_ selected: Set<Int>) -> String {
            guard !selected.isEmpty, !ranges.isEmpty else { return "" }
            if selected.count >= ranges.count && indices.allSatisfy(selected.contains) { return text }
            var output = ""
            for index in indices where selected.contains(index) {
                let start = index > 0 && selected.contains(index - 1)
                    ? ranges[index - 1].upperBound : ranges[index].lowerBound
                output += text[start..<ranges[index].upperBound]
            }
            return output
        }
    }

    public var segments: Segments { Segments(text: sensitive ? "" : text, ranges: ranges) }
    public var tokens: [String] { segments.map(String.init) }

    public func joined(_ selected: Set<Int>) -> String {
        guard !selected.isEmpty else { return "" }
        return segments.joined(selected)
    }
}

public struct ClipStore: Sendable {
    let vault: DataVault
    let writable: Bool

    public init(root: URL, writable: Bool = true) {
        self.init(vault: DataVault(root: root), writable: writable)
    }
    init(vault: DataVault, writable: Bool = true) {
        self.vault = vault
        self.writable = writable
    }

    static func name(_ phrases: Bool) -> String { phrases ? "phrases" : "history" }

    public func entries(phrases: Bool = false) throws -> [ClipEntry] {
        try vault.locked(write: writable) {
            let rows = try vault.read(Self.name(phrases), default: [ClipEntry]())
            return rows.filter(\.pinned) + rows.filter { !$0.pinned }
        }
    }

    private func change<T>(_ phrases: Bool, _ edit: (inout [ClipEntry]) throws -> T) throws -> T {
        guard writable else { throw TransferError.access }
        let name = Self.name(phrases)
        return try vault.locked {
            var rows = try vault.read(name, default: [ClipEntry]())
            let result = try edit(&rows)
            try vault.save(rows, name: name)
            return result
        }
    }

    static func validate(_ text: String) throws {
        guard text.utf8.count <= 1 << 20 else { throw TransferError.tooLarge }
        guard text.contains(where: { !$0.isWhitespace }) else { throw TransferError.empty }
    }

    @discardableResult
    public func add(_ text: String, sensitive: Bool = false) throws -> ClipEntry {
        try Self.validate(text)
        return try change(false) { rows in
            let old = rows.first { $0.text == text }
            let item = ClipEntry(text: text, sensitive: sensitive || old?.sensitive == true, pinned: old?.pinned == true)
            rows.removeAll { $0.text == text }
            rows.insert(item, at: 0)
            return item
        }
    }

    public func savePhrase(_ entry: ClipEntry) throws {
        guard !entry.sensitive else { throw TransferError.sensitive }
        try addPhrase(entry.text)
    }

    public func addPhrase(_ text: String) throws {
        try Self.validate(text)
        guard !ClipEntry.isSensitive(text) else { throw TransferError.sensitive }
        try change(true) { rows in
            if !rows.contains(where: { $0.text == text }) { rows.insert(ClipEntry(text: text, phrase: true), at: 0) }
        }
    }

    public func setPinned(_ pinned: Bool, for entry: ClipEntry) throws {
        try change(entry.phrase) { rows in
            guard let index = rows.firstIndex(of: entry) else { throw TransferError.conflict }
            rows[index].pinned = pinned
        }
    }

    public func edit(_ entry: ClipEntry, text: String) throws {
        try Self.validate(text)
        try change(entry.phrase) { rows in
            guard let index = rows.firstIndex(of: entry) else { throw TransferError.conflict }
            let sensitive = entry.sensitive || ClipEntry.isSensitive(text)
            guard !entry.phrase || !sensitive else { throw TransferError.sensitive }
            rows[index].text = text
            rows[index].sensitive = sensitive
        }
    }

    public func remove(_ entry: ClipEntry) throws { try remove([entry]) }

    public func remove(_ selected: [ClipEntry]) throws {
        guard let first = selected.first else { return }
        try change(first.phrase) { rows in
            let removed = Set(selected)
            guard removed.isSubset(of: rows) else { throw TransferError.conflict }
            rows.removeAll(where: removed.contains)
        }
    }
}
