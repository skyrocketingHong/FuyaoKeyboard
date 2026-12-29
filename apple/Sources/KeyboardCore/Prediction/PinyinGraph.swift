// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

/// One edge per syllable. The next edge, terminal range and maximum subtree
/// frequency are stored as indices to keep the keyboard's resident trie small.
struct PinyinGraph {
    static let file = "paths.tsv"
    static let limit = 2 << 20

    struct Match: Equatable {
        let text: String
        let frequency: Int?
        let cost: Double
        let abbreviated: Bool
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
        let text: String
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

    init(data: Data) throws {
        guard (1...Self.limit).contains(data.count), data.last == 10,
              let source = String(data: data, encoding: .utf8) else { throw ModelFailure.invalidPackage }
        var lines = 0, length = 0
        for byte in data {
            if byte == 10 {
                lines += 1
                guard lines <= 40_000, (1...129).contains(length) else { throw ModelFailure.invalidPackage }
                length = 0
            } else { length += 1 }
        }
        struct Row {
            let reading: Substring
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
        rows.sort {
            if $0.reading != $1.reading { return $0.reading < $1.reading }
            return $0.frequency == $1.frequency ? $0.text < $1.text : $0.frequency > $1.frequency
        }
        // Sorted readings share their leading nodes. No dictionary per node.
        var stack = [0], previous = Substring(), seen = Set<String>()
        for row in rows {
            try Task.checkCancellation()
            if row.reading != previous {
                seen.removeAll(keepingCapacity: true)
                previous = row.reading
                let sounds = row.reading.split(separator: " ")
                for (level, sound) in sounds.enumerated() {
                    // Six lowercase letters fit in 30 bits, first letter first.
                    let key = sound.utf8.reversed().reduce(UInt32(0)) { $0 << 5 | UInt32($1 - 96) }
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
            guard seen.insert(row.text).inserted else { throw ModelFailure.invalidPackage }
            nodes[stack.last!].count += 1
            let base = row.text.count == 1 ? 21.0 : 17.0
            entries.append(Entry(text: row.text, frequency: row.frequency, cost: max(1, base - log(Double(row.frequency)))))
        }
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
            if $0.abbreviated != $1.abbreviated { return !$0.abbreviated }
            if $0.cost != $1.cost { return $0.cost < $1.cost }
            return $0.text < $1.text
        }
        return Array(sorted.filter { seen.insert($0.text).inserted }.prefix(width))
    }

    /// Every returned path consumes every key. Abbreviated one-character
    /// fragments cannot form words by freely combining unrelated initials.
    func lookup(_ raw: String) throws -> [Match] {
        guard (2...128).contains(raw.utf8.count), raw.utf8.allSatisfy({ (97...122).contains($0) }) else { return [] }
        let keys = raw.utf8.map { UInt32($0 - 96) }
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
                            paths[cursor.offset].append(Match(text: head.text + word.text,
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
