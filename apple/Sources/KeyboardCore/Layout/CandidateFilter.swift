// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

public enum CandidateFilter: Int, Sendable, CaseIterable { case all, han, radical, strokes, emoji }

public struct CandidateGroup: Sendable {
    public let heading: String?
    public var words: [Candidate]
    public init(heading: String? = nil, words: [Candidate]) {
        self.heading = heading
        self.words = words
    }
}

public struct HanIndex: Sendable {
    public static let strokes = Array("一丨丿丶┐")
    public static let bundled: Self? = {
        guard let url = Bundle.main.url(forResource: "cjk_meta", withExtension: "bin"),
              let bytes = try? Data(contentsOf: url, options: .mappedIfSafe) else { return nil }
        return Self(bytes)
    }()

    private let data: Data
    private let offsets: [Int]

    // The Android index stores a big-endian radical and a count, then two strokes per byte.
    // Validate once. Expand only requested code points to keep the extension footprint small.
    public init?(_ data: Data) {
        var offsets = [Int]()
        var pos = data.startIndex
        for _ in 0x4e00..<0xa000 {
            guard pos + 3 <= data.endIndex, (0x4e...0x9f).contains(data[pos]) else { return nil }
            let count = Int(data[pos + 2])
            guard (1...64).contains(count), pos + 3 + (count + 1) / 2 <= data.endIndex else { return nil }
            offsets.append(pos)
            pos += 3
            for index in 0..<count {
                let pair = data[pos + index / 2]
                guard (index % 2 == 0 ? pair >> 4 : pair & 15) < Self.strokes.count else { return nil }
            }
            pos += (count + 1) / 2
        }
        guard pos == data.endIndex else { return nil }
        self.data = data
        self.offsets = offsets
    }

    public func info(_ scalar: Unicode.Scalar) -> (radical: String, order: String)? {
        let index = Int(scalar.value) - 0x4e00
        guard offsets.indices.contains(index) else { return nil }
        let pos = offsets[index]
        guard let radical = Unicode.Scalar(Int(data[pos]) * 256 + Int(data[pos + 1])) else { return nil }
        var order = ""
        for index in 0..<Int(data[pos + 2]) {
            let byte = data[pos + 3 + index / 2]
            order.append(Self.strokes[Int(index % 2 == 0 ? byte >> 4 : byte & 15)])
        }
        let component: String = switch radical {
        case "人" where order.hasPrefix("丿丨"): "亻"
        case "言" where order.hasPrefix("丶┐"): "讠"
        case "阜", "邑": order.hasPrefix("┐丨") || order.hasSuffix("┐丨") ? "阝" : String(radical)
        case "水" where order.hasPrefix("丶丶一"): "氵"
        case "手" where order.hasPrefix("一丨一"): "扌"
        case "艸" where order.hasPrefix("一丨丨"): "艹"
        default: String(radical)
        }
        return (component, order)
    }

    public func filter(_ words: [Candidate], mode: CandidateFilter, prefix: String = "") -> [CandidateGroup] {
        var result = [CandidateGroup]()
        var positions = [String: Int]()
        for word in words {
            let scalars = word.text.unicodeScalars
            guard let first = scalars.first else { continue }
            var heading: String?
            if mode == .emoji {
                guard scalars.contains(where: { $0.value == 0x20e3 || $0.value > 127 && $0.properties.isEmoji }) else { continue }
            } else {
                guard mode == .all || (scalars.count == 1 && first.properties.isIdeographic && word.text.wholeMatch(of: /\p{sc=Han}/) != nil) else { continue }
                let record = info(first)
                guard prefix.isEmpty || record?.order.hasPrefix(prefix) == true else { continue }
                if mode == .radical { heading = record?.radical ?? "?" }
                if mode == .strokes { heading = record.map { String($0.order.count) } ?? "?" }
            }
            let key = heading ?? ""
            if let position = positions[key] {
                result[position].words.append(word)
            } else {
                positions[key] = result.count
                result.append(CandidateGroup(heading: heading, words: [word]))
            }
        }
        if mode == .radical {
            result.sort { ($0.heading == "?" ? 0 : $0.words.count) > ($1.heading == "?" ? 0 : $1.words.count) }
        } else if mode == .strokes {
            result.sort { (Int($0.heading ?? "") ?? .max) < (Int($1.heading ?? "") ?? .max) }
        }
        return result
    }
}
