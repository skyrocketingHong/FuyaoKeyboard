// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

/// One edge per syllable. The next edge, terminal range and maximum subtree
/// frequency are stored as indices to keep the keyboard's resident trie small.
final class PinyinGraph {
    static let file = "paths.tsv"
    static let limit = 2 << 20

    struct Match: Equatable {
        let text: String
        let frequency: Int?
        let cost: Double
        let abbreviated: Bool
        var singles = 0
        var completion = 0
        var grade: Int { completion != 0 ? completion : abbreviated ? 1 : 0 }
    }

    private struct Node {
        let syllable: UInt32
        var child: Int32 = 0
        var sibling: Int32 = 0
        var maximum: Int32 = 0
        var offset: Int32 = 0
        var count: Int32 = 0
    }

    private struct Entry {
        let text: String?
        let offset: Int?
        let frequency: Int
        let cost: Double
    }

    private struct Cursor {
        let node: Int
        let offset: Int
        let short: Int
    }

    private var nodes = [Node(syllable: 0)]
    private var entries = [Entry]()
    private var t9Readings = [(word: String, reading: String)]()

    private let weights: SearchWeights?
    private let knowledge: KnowledgeLexicon?
    let enhanced: Bool

    private func text(_ entry: Entry) -> String {
        if let offset = entry.offset, let knowledge { return knowledge.word(at: offset) }
        return entry.text ?? ""
    }

    private static func syllable(_ sound: Substring) -> UInt32 {
        // Alphabetic syllables occupy the low 30 bits. Numeric and symbol
        // literals have their own namespace and can never become initials.
        if let first = sound.utf8.first, !(97...122).contains(first) { return 0x80000000 | UInt32(first) }
        return sound.utf8.reversed().reduce(UInt32(0)) { $0 << 5 | UInt32($1 - 96) }
    }

    func contextQuery(tokens: [String], logits: [Float]) -> [Float]? {
        guard enhanced, let weights else { return nil }
        return weights.contextQuery(tokens: tokens, logits: logits)
    }

    private var history: History?

    init(data: Data, weights: SearchWeights? = nil, knowledge: KnowledgeLexicon? = nil, preview: Bool = false, experiment: Bool = false) throws {
        self.weights = weights
        self.knowledge = knowledge
        enhanced = weights != nil && (preview || experiment || knowledge != nil)
        guard (1...(experiment ? 8 << 20 : Self.limit)).contains(data.count), data.last == 10,
              let source = String(data: data, encoding: .utf8) else { throw ModelFailure.invalidPackage }
        var lines = 0, length = 0
        for byte in data {
            if byte == 10 {
                lines += 1
                guard lines <= (experiment ? 100_000 : 40_000), (1...129).contains(length) else { throw ModelFailure.invalidPackage }
                length = 0
            } else { length += 1 }
        }
        struct Row {
            let reading: Substring
            var offset: Int?
            let text: String
            let frequency: Int
        }
        var rows = [Row]()
        rows.reserveCapacity(lines)
        for line in source.split(separator: "\n") {
            let parts = line.split(separator: "\t", omittingEmptySubsequences: false)
            guard parts.count == 3, (1...12).contains(parts[0].unicodeScalars.count),
                  parts[0].unicodeScalars.allSatisfy({ (0x3400...0x9fff).contains($0.value) }),
                  parts[2].first != "0", parts[2].utf8.allSatisfy({ (48...57).contains($0) }),
                  let frequency = Int(parts[2]), (1...10_000_000).contains(frequency) else {
                throw ModelFailure.invalidPackage
            }
            let sounds = parts[1].split(separator: " ", omittingEmptySubsequences: false)
            guard sounds.count == parts[0].unicodeScalars.count,
                  sounds.allSatisfy({ (1...6).contains($0.utf8.count) && $0.utf8.allSatisfy { (97...122).contains($0) } })
            else { throw ModelFailure.invalidPackage }
            rows.append(Row(reading: parts[1], text: String(parts[0]), frequency: frequency))
        }
        guard rows.count == lines else { throw ModelFailure.invalidPackage }
        if let knowledge, enhanced {
            knowledge.visit { reading, frequency, offset in
                rows.append(Row(reading: reading[...], offset: offset, text: knowledge.word(at: offset), frequency: frequency))
            }
        }
        rows.sort {
            if $0.reading != $1.reading { return $0.reading < $1.reading }
            if $0.frequency != $1.frequency { return $0.frequency > $1.frequency }
            if $0.text != $1.text { return $0.text < $1.text }
            return $0.offset != nil && $1.offset == nil
        }
        // Sorted readings share their leading nodes. No dictionary per node.
        var stack = [0], previous = Substring(), seen = Set<String>()
        var original = Set<String>()
        for row in rows {
            try Task.checkCancellation()
            if row.reading != previous {
                seen.removeAll(keepingCapacity: true)
                original.removeAll(keepingCapacity: true)
                previous = row.reading
                let sounds = row.reading.split(separator: " ")
                for (level, sound) in sounds.enumerated() {
                    // Six lowercase letters fit in 30 bits, first letter first.
                    let key = Self.syllable(sound[...])
                    if stack.count > level + 1 && nodes[stack[level + 1]].syllable == key { continue }
                    stack.removeLast(stack.count - level - 1)
                    let parent = stack[level]
                    let index = nodes.count
                    nodes.append(Node(syllable: key, sibling: nodes[parent].child))
                    nodes[parent].child = Int32(index)
                    stack.append(index)
                }
                stack.removeLast(stack.count - sounds.count - 1)
                for index in stack { nodes[index].maximum = max(nodes[index].maximum, Int32(row.frequency)) }
                nodes[stack.last!].offset = Int32(entries.count)
            }
            if row.offset == nil, !original.insert(row.text).inserted { throw ModelFailure.invalidPackage }
            guard seen.insert(row.text).inserted else { continue }
            if enhanced, row.text.utf16.count <= 6, row.text.unicodeScalars.allSatisfy({ (0x3400...0x9fff).contains($0.value) }) {
                t9Readings.append((row.text, String(row.reading)))
            }
            nodes[stack.last!].count += 1
            let base = row.text.count == 1 ? 21.0 : 17.0
            entries.append(Entry(text: row.offset == nil ? row.text : nil, offset: row.offset, frequency: row.frequency, cost: max(1, base - log(Double(row.frequency)))))
        }
        t9Readings.sort { $0.word < $1.word }
    }

    /// A compact reverse index avoids a heap-allocated array for every word.
    func readings(_ word: String) -> ArraySlice<(word: String, reading: String)> {
        var lo = 0, hi = t9Readings.count
        while lo < hi {
            let mid = (lo + hi) / 2
            if t9Readings[mid].word < word { lo = mid + 1 } else { hi = mid }
        }
        return t9Readings[lo...].prefix { $0.word == word }
    }

    func contains(_ text: String, syllables: [String]) -> Bool {
        guard text.unicodeScalars.count == syllables.count, syllables.count <= 12 else { return false }
        var index = 0
        for sound in syllables {
            guard (1...6).contains(sound.utf8.count), sound.utf8.allSatisfy({ (97...122).contains($0) }) else { return false }
            let key = Self.syllable(sound[...])
            var child = Int(nodes[index].child)
            while child != 0, nodes[child].syllable != key { child = Int(nodes[child].sibling) }
            guard child != 0 else { return false }
            index = child
        }
        let node = nodes[index]
        return (0..<Int(node.count)).contains { self.text(entries[Int(node.offset) + $0]) == text }
    }

    private func priority(_ a: Cursor, _ b: Cursor) -> Bool {
        if a.short != b.short { return a.short < b.short }
        if a.offset != b.offset { return a.offset > b.offset }
        let lhs = nodes[a.node].maximum, rhs = nodes[b.node].maximum
        return lhs == rhs ? a.node < b.node : lhs > rhs
    }

    private func frontier(_ items: [Cursor]) -> [Cursor] {
        var seen = Set<Int>()
        return Array(items.sorted(by: priority).filter { seen.insert($0.node * 129 + $0.offset).inserted }.prefix(64))
    }

    private func best(_ items: [Match], width: Int) -> [Match] {
        var seen = Set<String>()
        let sorted = items.sorted {
            if $0.grade != $1.grade { return $0.grade < $1.grade }
            if $0.cost != $1.cost { return $0.cost < $1.cost }
            return $0.text < $1.text
        }
        let unique = sorted.filter { seen.insert($0.text).inserted }
        guard weights != nil, unique.count > width, let short = unique.firstIndex(where: \.abbreviated) else {
            return Array(unique.prefix(width))
        }
        // Keep both ways of typing viable, filling unused slots from either side.
        let full = min(short, max(width / 2, width - (unique.count - short)))
        return Array(unique.prefix(full) + unique[short...].prefix(width - full))
    }

    /// Grades 0 and 1 consume every key. Partial suffixes (2) and one omitted
    /// syllable (4) are tap-only alternatives, never reusable search prefixes.
    func lookup(_ raw: String, context: String = "", reduced: Bool = false, query: [Float]? = nil) throws -> [Match] {
        guard (2...128).contains(raw.utf8.count),
              raw.utf8.allSatisfy({ (97...122).contains($0) }) || (enhanced && KnowledgeLexicon.mixed(raw))
        else { return [] }
        let keys = raw.lowercased().utf8.map {
            (97...122).contains($0) ? UInt32($0 - 96) : 0x80000000 | UInt32($0)
        }
        if let query, !enhanced || query.count != 16 || !query.allSatisfy({ abs($0) <= 8 }) {
            throw ModelFailure.invalidOutput
        }
        if let weights {
            return try lattice(keys, previous: context.unicodeScalars.last?.value ?? 0,
                               weights: weights, reduced: reduced, query: query)
        }
        let end = keys.count
        var paths = [[Match]](repeating: [], count: end + 1)
        paths[0] = [Match(text: "", frequency: nil, cost: 0, abbreviated: false)]
        var visits = 0, joins = 0
        for start in keys.indices where !paths[start].isEmpty {
            try Task.checkCancellation()
            let width = end > 24 || paths[start].count > 8 ? 12 : 8
            let prefix = best(paths[start], width: width)
            var active = [Cursor(node: 0, offset: start, short: 0)]
            for depth in 1...12 {
                var next = [Cursor]()
                for cursor in active where cursor.offset < end {
                    var child = nodes[cursor.node].child
                    let at = cursor.offset
                    while child > 0 {
                        visits += 1
                        guard visits <= 250_000 else { return [] }
                        let index = Int(child)
                        let node = nodes[index]
                        child = node.sibling
                        var sound = node.syllable
                        guard sound & 31 == keys[at] else { continue }
                        var offset = at
                        while sound > 0, offset < end, sound & 31 == keys[offset] {
                            sound >>= 5
                            offset += 1
                        }
                        if sound == 0 {
                            next.append(Cursor(node: index, offset: offset, short: cursor.short))
                        }
                        if sound != 0 || offset > at + 1 {
                            next.append(Cursor(node: index, offset: at + 1, short: cursor.short + 1))
                        }
                        if offset >= at + 2, (sound != 0 || offset > at + 2), keys[at + 1] == 8,
                           keys[at] == 26 || keys[at] == 3 || keys[at] == 19 {
                            next.append(Cursor(node: index, offset: at + 2, short: cursor.short + 1))
                        }
                        if next.count > 128 { next = frontier(next) }
                    }
                }
                if next.isEmpty { break }
                active = frontier(next)
                for cursor in active where cursor.short == 0 || depth > 1 {
                    let node = nodes[cursor.node]
                    for i in 0..<min(12, Int(node.count)) {
                        let word = entries[Int(node.offset) + i]
                        for head in prefix where head.text.count + depth <= 32 {
                            joins += 1
                            guard joins <= 24_000 else { return [] }
                            let cost = head.cost + word.cost + 1.25 * Double(cursor.short)
                            paths[cursor.offset].append(Match(text: head.text + text(word),
                                frequency: start == 0 ? word.frequency : nil, cost: cost,
                                abbreviated: head.abbreviated || cursor.short > 0))
                        }
                        if paths[cursor.offset].count > 64 { paths[cursor.offset] = best(paths[cursor.offset], width: 12) }
                    }
                }
            }
        }
        return best(paths[end], width: 8)
    }
}

private extension PinyinGraph {
    struct Arc: Hashable {
        let node: Int
        let start: Int
        let short: Int
    }
    struct Cut {
        let arcs: [Arc]
        let paths: [Match]
        let visits: Int
        let joins: Int
    }
    struct History {
        let keys: [UInt32]
        let previous: UInt32
        let query: [Float]?
        let reduced: Bool
        let cuts: [Cut]
    }

    /// A frequently restarted suffix must not crowd out the whole abbreviation.
    func shortlist(_ arcs: [Arc], limit: Int) -> [Arc] {
        guard enhanced, arcs.count > limit else { return Array(arcs.prefix(limit)) }
        let full = Array(arcs.lazy.filter { $0.start == 0 }.prefix(8))
        let reserved = Set(full)
        return full + arcs.lazy.filter { !reserved.contains($0) }.prefix(limit - full.count)
    }

    /// Every transition ends at the current key, including unfinished words.
    /// Suffix edits therefore leave all cuts through the common prefix valid.
    func lattice(_ keys: [UInt32], previous: UInt32, weights: SearchWeights, reduced: Bool, query: [Float]?) throws -> [Match] {
        let origin = Match(text: "", frequency: nil, cost: 0, abbreviated: false)
        var cuts = [Cut(arcs: [], paths: [origin], visits: 0, joins: 0)]
        if let history, previous == history.previous, reduced == history.reduced, history.query == query {
            var common = 0
            while common < min(keys.count, history.keys.count), keys[common] == history.keys[common] { common += 1 }
            cuts = Array(history.cuts.prefix(common + 1))
        }
        // A warm search must respect the same work bounds as a cold replay.
        var visits = cuts.last!.visits, joins = cuts.last!.joins
        while cuts.count <= keys.count {
            try Task.checkCancellation()
            let end = cuts.count
            var edges = [Arc]()
            for pos in max(0, end - 6)..<end {
                if end - pos > 1 && keys[pos..<end].contains(where: { $0 > 31 }) { continue }
                let key = keys[pos..<end].reversed().reduce(UInt32(0)) { $0 << 5 | $1 }
                let abbreviated = pos + 1 == end || (pos + 2 == end && keys[pos + 1] == 8 &&
                    (keys[pos] == 26 || keys[pos] == 3 || keys[pos] == 19))
                func extend(_ arc: Arc) {
                    var child = Int(nodes[arc.node].child)
                    while child != 0 {
                        visits += 1
                        if visits > 500_000 || edges.count >= 8_192 { return }
                        let sound = nodes[child].syllable
                        if sound == key {
                            edges.append(Arc(node: child, start: arc.start, short: arc.short))
                        } else if abbreviated && sound < 0x80000000 && sound & (pos + 1 == end ? 31 : 1023) == key {
                            edges.append(Arc(node: child, start: arc.start, short: arc.short + 1))
                        }
                        child = Int(nodes[child].sibling)
                    }
                }
                if !cuts[pos].paths.isEmpty { extend(Arc(node: 0, start: pos, short: 0)) }
                for arc in cuts[pos].arcs { extend(arc) }
                guard visits <= 500_000, edges.count < 8_192 else { return [] }
            }
            let width = reduced ? 8 : min(48, 8 + 2 * end)
            var seen = Set<Int>()
            let active = edges.sorted {
                if $0.short != $1.short { return $0.short < $1.short }
                return nodes[$0.node].maximum > nodes[$1.node].maximum
            }.filter { seen.insert($0.node * 129 + $0.start).inserted }
            let pending = shortlist(active.filter { nodes[$0.node].child != 0 }, limit: reduced ? 32 : 64)
            var candidates = [Match]()
            var singles = [Int: [(entry: Entry, word: String)]]()
            var whole = [Arc]()
            func add(_ arc: Arc, _ entry: Entry, _ word: String) throws {
                let right = word.unicodeScalars.first!.value
                for prefix in cuts[arc.start].paths where prefix.text.utf16.count + word.utf16.count <= 32 {
                    joins += 1
                    if joins > 120_000 { throw ModelFailure.timeout }
                    let left = prefix.text.unicodeScalars.last?.value ?? previous
                    let gain = weights.transition(left, right, query: query)
                    let cost = prefix.cost + entry.cost + 1.25 * Double(arc.short) - gain
                    candidates.append(Match(text: prefix.text + word, frequency: arc.start == 0 ? entry.frequency : nil,
                                            cost: cost, abbreviated: prefix.abbreviated || arc.short != 0))
                }
                if candidates.count > width * 4 { candidates = best(candidates, width: width) }
            }
            for arc in active {
                try Task.checkCancellation()
                let node = nodes[arc.node]
                guard node.count > 0 else { continue }
                let lone = arc.short > 0 && text(entries[Int(node.offset)]).utf16.count == 1
                if !lone { whole.append(arc); continue }
                guard enhanced else { continue }
                for i in 0..<min(12, Int(node.count)) {
                    let entry = entries[Int(node.offset) + i]
                    singles[arc.start, default: []].append((entry, text(entry)))
                }
            }
            for arc in shortlist(whole, limit: 64) {
                let node = nodes[arc.node]
                for i in 0..<min(12, Int(node.count)) {
                    let entry = entries[Int(node.offset) + i]
                    try add(arc, entry, text(entry))
                }
            }
            // Compare the bounded pool against each prefix before pruning to eight.
            // Multi-character or fully spelled arcs reset the run of single initials.
            for start in singles.keys.sorted() {
                var used = Set<String>()
                let shortlist = singles[start]!.sorted {
                    $0.entry.frequency == $1.entry.frequency ? $0.word < $1.word : $0.entry.frequency > $1.entry.frequency
                }.filter { used.insert($0.word).inserted }.prefix(48)
                var byBoundary = [UInt32: [(word: String, frequency: Int, cost: Double)]]()
                for prefix in cuts[start].paths where prefix.singles < 3 && prefix.text.utf16.count < 32 {
                    try Task.checkCancellation()
                    let left = prefix.text.unicodeScalars.last?.value ?? previous
                    if byBoundary[left] == nil {
                        var scored = [(word: String, frequency: Int, cost: Double)]()
                        for (entry, word) in shortlist {
                            let gain = weights.transition(left, word.unicodeScalars.first!.value, query: query)
                            scored.append((word, entry.frequency, entry.cost - gain))
                        }
                        scored.sort { $0.cost == $1.cost ? $0.word < $1.word : $0.cost < $1.cost }
                        byBoundary[left] = Array(scored.prefix(8))
                    }
                    for item in byBoundary[left]! {
                        joins += 1
                        if joins > 120_000 { throw ModelFailure.timeout }
                        candidates.append(Match(text: prefix.text + item.word, frequency: start == 0 ? item.frequency : nil,
                                                cost: prefix.cost + item.cost + 1.25 + 2.0,
                                                abbreviated: true, singles: prefix.singles + 1))
                    }
                    if candidates.count > width * 4 { candidates = best(candidates, width: width) }
                }
            }
            cuts.append(Cut(arcs: pending, paths: best(candidates, width: width), visits: visits, joins: joins))
        }
        try Task.checkCancellation()
        history = History(keys: keys, previous: previous, query: query, reduced: reduced, cuts: cuts)
        let complete = best(cuts[keys.count].paths.filter { !$0.abbreviated || $0.text.count > 1 }, width: 24)
        guard enhanced else { return complete }
        return try complete + completions(keys, cuts: cuts, existing: Set(complete.map(\.text)))
    }

    func completions(_ keys: [UInt32], cuts: [Cut], existing: Set<String>) throws -> [Match] {
        var result = [Match]()
        for n in 0...min(5, keys.count) where n != 1 {
            let pos = keys.count - n
            guard !keys[pos...].contains(where: { $0 > 31 }) else { continue }
            let tail = keys[pos...].reversed().reduce(UInt32(0)) { $0 << 5 | $1 }
            var starts = cuts[pos].arcs
            if n > 0 { starts.append(Arc(node: 0, start: pos, short: 0)) }
            for arc in starts {
                try Task.checkCancellation()
                guard let head = cuts[arc.start].paths.first else { continue }
                var index = nodes[arc.node].child
                while index != 0 {
                    let node = nodes[Int(index)]
                    index = node.sibling
                    let sound = node.syllable
                    guard sound < 0x80000000 else { continue }
                    if n > 0 {
                        let remaining = sound >> (5 * n)
                        guard sound & ((1 << (5 * n)) - 1) == tail, (1...1023).contains(remaining),
                              !(n == 2 && keys[pos + 1] == 8 && [26, 3, 19].contains(keys[pos])) else { continue }
                    }
                    for i in 0..<min(2, Int(node.count)) {
                        let entry = entries[Int(node.offset) + i]
                        let word = text(entry)
                        guard (n > 0 || word.count >= 3), !existing.contains(word),
                              word.unicodeScalars.allSatisfy({ (0x3400...0x9fff).contains($0.value) }),
                              head.text.count + word.count <= 32, !existing.contains(head.text + word) else { continue }
                        let grade = n == 0 ? 4 : 2
                        result.append(Match(text: head.text + word, frequency: arc.start == 0 ? entry.frequency : nil,
                                            cost: head.cost + 17 - log(Double(entry.frequency)) + Double(grade),
                                            abbreviated: true, completion: grade))
                    }
                }
            }
        }
        return best(result, width: 2)
    }
}

extension PinyinGraph {
    func reset() { history = nil }
}
