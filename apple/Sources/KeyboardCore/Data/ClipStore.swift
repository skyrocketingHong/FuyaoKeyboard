// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import NaturalLanguage
import RegexBuilder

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
        if text.contains(/(?i)验证码|动态码|密码|口令|密钥|one[- ]time|pass(word|code)|^\s*[0-9]{4,8}\s*$/) {
            return true
        }
        // Swift word boundaries follow the user's script. Build that index
        // only if the text contains a potential stand-alone sensitive marker.
        let marker = /(?i)otp|pin|token|secret/
        guard text.contains(marker) else { return false }
        return text.contains(Regex {
            Anchor.wordBoundary
            marker
            Anchor.wordBoundary
        })
    }

    // Only try an email at the beginning of its local part. Otherwise every
    // suffix of a long ASCII word would be scanned again looking for an @.
    private static let protectedTokens = try! NSRegularExpression(
        pattern: #"https?://[^\s，。！？、]+|(?<![a-z0-9._%+-])[a-z0-9._%+-]++@[a-z0-9.-]+\.[a-z]{2,}|[\p{N}\p{nt=Numeric}]+(?:[.-][\p{N}\p{nt=Numeric}]+)*"#,
        options: .caseInsensitive)

    /// URLs, addresses and numbers stay intact. Every other token is a complete
    /// grapheme or a local NaturalLanguage word, never a partial UTF-16 range.
    public var segments: Segments {
        guard !sensitive, !Task.isCancelled, !text.isEmpty, text.utf8.count <= ClipStore.maximumBytes else {
            return Segments(text: "", ends: [])
        }
        // A single Latin word has no internal boundaries. Avoid building
        // tokenizer and regular-expression buffers for very long identifiers.
        if text.utf8.allSatisfy({ (65...90).contains($0) || (97...122).contains($0) }) {
            return Segments(text: text, ends: [UInt32(text.utf8.count)])
        }
        var ends = [UInt32]()
        let tokenizer = NLTokenizer(unit: .word)
        var cursor = text.startIndex
        func append(through end: String.Index) {
            // Validated clipboard entries are at most 1 MiB. Gaps between
            // adjacent tokens contain only whitespace, so one offset suffices.
            ends.append(UInt32(text.utf8.distance(from: text.startIndex, to: end)))
            cursor = end
        }
        func finishGap(until end: String.Index) {
            while cursor < end && !Task.isCancelled {
                let next = text.index(after: cursor)
                if text[cursor].isWhitespace { cursor = next }
                else { append(through: next) }
            }
        }
        func fill(until end: String.Index) {
            guard cursor < end, !Task.isCancelled else { return }
            if text[cursor..<end].contains(where: { $0.isLetter || $0.isNumber }) {
                if tokenizer.string == nil { tokenizer.string = text }
                tokenizer.enumerateTokens(in: cursor..<end) { range, _ in
                    guard !Task.isCancelled else { return false }
                    guard range.lowerBound >= cursor, range.upperBound <= end,
                          String.Index(range.lowerBound, within: text) != nil,
                          String.Index(range.upperBound, within: text) != nil else { return true }
                    finishGap(until: range.lowerBound)
                    append(through: range.upperBound)
                    return true
                }
            }
            finishGap(until: end)
        }
        Self.protectedTokens.enumerateMatches(in: text, range: NSRange(text.startIndex..., in: text)) { match, _, stop in
            if Task.isCancelled { stop.pointee = true; return }
            guard let match, let range = Range(match.range, in: text), range.lowerBound >= cursor,
                  let start = String.Index(range.lowerBound, within: text) else { return }
            let end = String.Index(range.upperBound, within: text)
                ?? text.rangeOfComposedCharacterSequence(at: range.upperBound).upperBound
            fill(until: start)
            append(through: end)
        }
        fill(until: text.endIndex)
        guard !Task.isCancelled else { return Segments(text: "", ends: []) }
        return Segments(text: text, ends: ends)
    }

    /// Immutable snapshot so selection changes never need a second tokenizer pass.
    public struct Segments: RandomAccessCollection, Sendable {
        fileprivate let text: String
        fileprivate let ends: [UInt32]

        public var startIndex: Int { ends.startIndex }
        public var endIndex: Int { ends.endIndex }

        private func span(_ index: Int) -> Substring {
            let start = index == 0 ? 0 : Int(ends[index - 1])
            let lower = text.utf8.index(text.startIndex, offsetBy: start)
            let upper = text.utf8.index(text.startIndex, offsetBy: Int(ends[index]))
            return text[lower..<upper]
        }

        public subscript(position: Int) -> Substring { span(position).drop(while: \.isWhitespace) }

        public func joined(_ selected: Set<Int>) -> String {
            guard !selected.isEmpty, !isEmpty else { return "" }
            if selected.count >= count && indices.allSatisfy(selected.contains) { return text }
            var output = ""
            for index in selected.sorted() where indices.contains(index) {
                output += index > 0 && selected.contains(index - 1) ? span(index) : self[index]
            }
            return output
        }
    }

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

    fileprivate static let maximumBytes = 1 << 20

    static func validate(_ text: String) throws {
        guard text.utf8.count <= maximumBytes else { throw TransferError.tooLarge }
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
