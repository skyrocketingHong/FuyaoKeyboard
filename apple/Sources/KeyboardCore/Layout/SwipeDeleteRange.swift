// SPDX-License-Identifier: LGPL-2.1-or-later
import CoreFoundation
import Foundation

/// A single drag owns a bounded snapshot. The host is never edited during tracking.
public struct SwipeDeleteRange: Sendable {
    public enum Unit: Sendable {
        case word, character, composition

        public var spacing: Double { self == .character ? 10 : 44 }
        public var threshold: Double { self == .character ? 10 : 12 }

        public func inwardDistance(dx: Double, dy: Double, keyOnLeft: Bool, active: Bool) -> Double? {
            let distance = keyOnLeft ? dx : -dx
            guard dx.isFinite, dy.isFinite, active || (distance >= threshold && distance > abs(dy)) else { return nil }
            return max(0, distance)
        }

        public func steps(at distance: Double, limit: Int) -> Int {
            guard distance.isFinite, distance >= threshold, limit > 0 else { return 0 }
            return min(limit, max(1, Int(min(distance / spacing, Double(limit)).rounded())))
        }
    }

    public struct Snapshot: Equatable, Sendable {
        let document: UUID?
        let before: String
        let after: String?
        let clipped: Bool

        public init?(document: UUID? = nil, before: String?, after: String? = nil, selected: String? = nil) {
            guard selected?.isEmpty != false else { return nil }
            let source = before ?? ""
            let left = source.suffix(64)
            let right = after?.prefix(16)
            // Bound bytes too: one grapheme can contain arbitrarily many combining marks.
            guard left.utf8.count <= 1024, (right?.utf8.count ?? 0) <= 256 else { return nil }
            self.document = document
            self.before = String(left)
            self.after = right.map(String.init)
            clipped = left.startIndex != source.startIndex
            if let right, !right.isEmpty {
                let joined = self.before + right
                let caret = joined.utf8.index(joined.startIndex, offsetBy: left.utf8.count)
                guard String.Index(caret, within: joined) != nil else { return nil }
            }
        }

        private func sameAnchor(as other: Self) -> Bool {
            guard document == other.document else { return false }
            switch (after, other.after) {
            case let (.some(lhs), .some(rhs)): return lhs.utf8.elementsEqual(rhs.utf8)
            case (nil, nil): return true
            default: return false
            }
        }

        public static func == (lhs: Self, rhs: Self) -> Bool {
            lhs.clipped == rhs.clipped && lhs.sameAnchor(as: rhs) && lhs.before.utf8.elementsEqual(rhs.before.utf8)
        }

        fileprivate func confirmsDeletion(from previous: Self) -> Bool {
            guard sameAnchor(as: previous), !previous.before.isEmpty else { return false }
            let remaining = previous.before.dropLast()
            if before.utf8.elementsEqual(remaining.utf8) { return true }
            // A windowed proxy may reveal earlier text as the caret moves left.
            guard !remaining.isEmpty, !before.utf8.elementsEqual(previous.before.utf8),
                  before.count <= previous.before.count || before.utf16.count <= previous.before.utf16.count else { return false }
            return before.suffix(remaining.count).utf8.elementsEqual(remaining.utf8)
        }
    }

    public let unit: Unit
    private let snapshot: Snapshot
    private let stops: [String.Index]
    public var limit: Int { stops.count - 1 }

    public init?(_ snapshot: Snapshot, unit: Unit) {
        let text = snapshot.before
        guard !text.isEmpty, !text.hasSuffix("\u{fffd}"), text.unicodeScalars.last?.value != 0x200D else { return nil }
        if snapshot.document != nil, ClipEntry.isSensitive(text) { return nil }
        self.snapshot = snapshot
        self.unit = unit
        if unit == .composition {
            guard !snapshot.clipped else { return nil }
            stops = [text.endIndex, text.startIndex]
            return
        }
        let minimum = Self.firstSafeBoundary(text, clipped: snapshot.clipped)
        var boundaries = [text.endIndex]
        if unit == .character {
            boundaries.append(contentsOf: text[minimum...].indices.reversed())
        } else {
            // Word-boundary tokenization preserves punctuation, paragraph breaks
            // and whitespace, which ordinary linguistic tokens can omit.
            let span = CFRangeMake(0, text.utf16.count)
            guard let tokenizer = CFStringTokenizerCreate(nil, text as CFString, span,
                kCFStringTokenizerUnitWordBoundary, Locale(identifier: "zh-Hans") as CFLocale) else { return nil }
            var starts = [String.Index]()
            while !CFStringTokenizerAdvanceToNextToken(tokenizer).isEmpty {
                let offset = CFStringTokenizerGetCurrentTokenRange(tokenizer).location
                guard offset >= 0, offset < span.length else { continue }
                let raw = text.utf16.index(text.startIndex, offsetBy: offset)
                guard let start = String.Index(raw, within: text), start >= minimum else { continue }
                if start != text.startIndex, !text[start].isNewline {
                    let prior = text[text.index(before: start)]
                    if prior.isWhitespace && !prior.isNewline { continue }
                }
                starts.append(start)
            }
            boundaries.append(contentsOf: starts.reversed())
        }
        guard boundaries.count > 1 else { return nil }
        stops = boundaries
    }

    private static func firstSafeBoundary(_ text: String, clipped: Bool) -> String.Index {
        var first = text.startIndex
        if text.unicodeScalars.first?.value == 0xFFFD || text.unicodeScalars.first?.value == 0x200D ||
            text.unicodeScalars.first?.properties.isGraphemeExtend == true {
            first = text.index(after: first)
        }
        guard clipped else { return first }
        if !text[first...].isEmpty, !text[first].isWhitespace {
            // Skip a partial first word and any regional indicators whose pairing was cut.
            repeat { first = text.index(after: first) }
            while first < text.endIndex && text[first].unicodeScalars.allSatisfy({ (0x1F1E6...0x1F1FF).contains($0.value) })
        }
        return first
    }

    public func text(at steps: Int) -> Substring {
        snapshot.before[stops[min(max(0, steps), limit)]...]
    }

    /// UITextDocumentProxy has no arbitrary selection API. Send one backspace only
    /// after validating the prior edit. A stale proxy may be read again, never retried.
    @MainActor @discardableResult
    public func commit(steps: Int, read: () -> Snapshot?, deleteBackward: () -> Void) async -> Bool {
        guard snapshot.document != nil, steps > 0, steps <= limit, !Task.isCancelled,
              read() == snapshot else { return false }
        var previous = snapshot
        for (offset, _) in text(at: steps).enumerated() {
            if offset > 0, offset.isMultiple(of: 4) {
                await Task.yield()
                guard !Task.isCancelled, read() == previous else { return false }
            }
            guard !Task.isCancelled else { return false }
            deleteBackward()
            guard var next = read() else { return false }
            for _ in 0..<3 where next == previous {
                do { try await Task.sleep(for: .milliseconds(8)) } catch { return false }
                guard let current = read() else { return false }
                next = current
            }
            guard next.confirmsDeletion(from: previous) else { return false }
            previous = next
        }
        return true
    }
}
