// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

public struct PickerGroup: Codable, Sendable {
    public let name: [String: String]
    public let mark: String
    public var items: [String]
    public var title: String { name[Locale.current.language.languageCode?.identifier ?? "en"] ?? name["en"] ?? mark }

    public init(title: String, mark: String, items: [String]) {
        self.name = ["en": title]
        self.mark = mark
        self.items = items
    }
}

public struct KeyboardCatalog: Decodable, Sendable {
    public let symbols: [PickerGroup]
    public let emoji: [PickerGroup]
    public let emoticons: [PickerGroup]
    public let popups: [String: [String]]
    let variants: [[String]]
    let up: [String: String]
    let down: [String: String]
    let english: [String: String]

    public static let bundled: Self? = {
        guard let url = Bundle.main.url(forResource: "KeyboardCatalog", withExtension: "json"),
              let data = try? Data(contentsOf: url) else { return nil }
        return try? JSONDecoder().decode(Self.self, from: data)
    }()

    public func alternates(_ value: String) -> [String] {
        if let group = variants.first(where: { $0.contains(value) }) {
            return [value] + group.filter { $0 != value }
        }
        return popups[value] ?? []
    }
}

public struct PickerGrid: Sendable {
    public let starts: [Int]
    public let cells: [String?]
    public let rows: Int

    public init(groups: [[String]], rows: Int) {
        self.rows = max(1, rows)
        var cells = [String?]()
        var starts = [Int]()
        for items in groups {
            while cells.count % self.rows != 0 { cells.append(nil) }
            starts.append(cells.count)
            cells.append(contentsOf: items.map(Optional.some))
        }
        self.cells = cells
        self.starts = starts
    }

    public func category(at position: Int) -> Int {
        starts.lastIndex { $0 <= position } ?? 0
    }
}

public struct EmojiKeywords: Sendable {
    private var words = [String: String]()

    public init(aliases: String, locales: String, language: String) {
        for line in aliases.split(whereSeparator: \.isNewline) {
            let parts = line.split(separator: "\t", maxSplits: 1)
            guard parts.count == 2 else { continue }
            for key in parts[0].split(separator: " ") {
                words[key.replacingOccurrences(of: "\u{fe0f}", with: ""), default: ""] += " " + parts[1].lowercased()
            }
        }
        let lines = locales.split(whereSeparator: \.isNewline)
        guard let header = lines.first?.split(separator: "\t"),
              let index = header.firstIndex(of: Substring(language)) ?? header.firstIndex(of: "en") else { return }
        for line in lines.dropFirst() {
            let parts = line.split(separator: "\t", omittingEmptySubsequences: false)
            if index < parts.count {
                words[String(parts[0]), default: ""] += " " + parts[index].lowercased()
            }
        }
    }

    public static func load(language: String) -> Self {
        func resource(_ file: String) -> String {
            guard let url = Bundle.main.url(forResource: file, withExtension: "tsv") else { return "" }
            return (try? String(contentsOf: url, encoding: .utf8)) ?? ""
        }
        return Self(aliases: resource("emoji_keywords"), locales: resource("emoji_locales"), language: language)
    }

    public func search(_ query: String, catalog: [String], names: [String: String] = [:]) -> [String] {
        let terms = query.lowercased().split(whereSeparator: \.isWhitespace)
        guard !terms.isEmpty else { return catalog }
        return catalog.filter { value in
            let key = value.replacingOccurrences(of: "\u{fe0f}", with: "")
            let tags = words[key] ?? ""
            return terms.allSatisfy { tags.contains($0) || names[value]?.contains($0) == true || value.contains($0) }
        }
    }
}

/// Unicode releases are data-only. Keep builtin group order and append new base sequences.
public struct EmojiRelease: Sendable {
    public static let builtinVersion = "18.0"
    public static let limit = 2 * 1024 * 1024
    public let version: String
    public let groups: [PickerGroup]
    public let names: [String: String]
    public static var url: URL { KeyboardStorage.sharedRoot.appending(path: "emoji-test.txt") }

    public static func installed(in catalog: KeyboardCatalog) -> Self? {
        guard let data = try? Data(contentsOf: url, options: .mappedIfSafe) else { return nil }
        return Self(data: data, catalog: catalog)
    }

    public init?(data: Data, catalog: KeyboardCatalog) {
        guard (1...Self.limit).contains(data.count), let text = String(data: data, encoding: .utf8),
              text.hasPrefix("# emoji-test.txt"), text.trimmingCharacters(in: .whitespacesAndNewlines).hasSuffix("#EOF") else { return nil }
        let categories = ["Smileys & Emotion", "People & Body", "Animals & Nature", "Food & Drink",
                          "Travel & Places", "Activities", "Objects", "Symbols", "Flags"]
        var groups = catalog.emoji
        guard groups.count == categories.count else { return nil }
        let baseline = Set(groups.flatMap(\.items))
        let allowed = Set(baseline.flatMap(\.unicodeScalars))
        var seen = Set<String>(), found = Set<String>(), names = [String: String]()
        var category: Int?, version: String?, count: Int?
        func suffix(_ line: Substring) -> String {
            String(line.drop(while: { $0 != ":" }).dropFirst()).trimmingCharacters(in: .whitespaces)
        }
        for line in text.split(whereSeparator: \.isNewline) {
            guard line.utf8.count <= 1024 else { return nil }
            if line.hasPrefix("# group:") {
                let key = suffix(line)
                guard seen.insert(key).inserted else { return nil }
                category = categories.firstIndex(of: key)
                guard category != nil || key == "Component" else { return nil }
            } else if line.hasPrefix("# Version:") {
                let value = suffix(line)
                guard version == nil, value.wholeMatch(of: /[1-9][0-9]?\.[0-9]{1,2}/) != nil,
                      value.compare(Self.builtinVersion, options: .numeric) != .orderedAscending else { return nil }
                version = value
            } else if line.hasPrefix("# fully-qualified") {
                guard count == nil, let total = Int(suffix(line)) else { return nil }
                count = total
            } else if !line.hasPrefix("#") {
                let sections = line.split(separator: "#", maxSplits: 1)
                guard sections.count == 2 else { return nil }
                let fields = sections[0].split(separator: ";")
                guard fields.count == 2 else { return nil }
                let status = fields[1].trimmingCharacters(in: .whitespaces)
                if ["component", "minimally-qualified", "unqualified"].contains(status) { continue }
                guard status == "fully-qualified", let category, count == nil else { return nil }
                let tokens = fields[0].split(separator: " ")
                guard (1...16).contains(tokens.count) else { return nil }
                var value = ""
                for token in tokens {
                    guard (4...6).contains(token.count), let code = UInt32(token, radix: 16), let scalar = Unicode.Scalar(code),
                          allowed.contains(scalar) || (0x1f000...0x1faff).contains(code) else { return nil }
                    value.unicodeScalars.append(scalar)
                }
                let details = sections[1].split(separator: " ", maxSplits: 2)
                guard details.first == Substring(value), value.count == 1,
                      let first = value.unicodeScalars.first, !first.properties.isEmojiModifier,
                      first.value > 127 || value.unicodeScalars.map(\.value).dropFirst() == [0xfe0f, 0x20e3],
                      found.insert(value).inserted, found.count <= 10000 else { return nil }
                if !value.unicodeScalars.contains(where: { $0.properties.isEmojiModifier }) {
                    if !baseline.contains(value) { groups[category].items.append(value) }
                    if details.count == 3 { names[value] = details[2].lowercased() }
                }
            }
        }
        guard let version, count == found.count, baseline.isSubset(of: found),
              Set(categories).isSubset(of: seen) else { return nil }
        self.version = version
        self.names = names
        self.groups = groups
    }

    public static func tinted(_ original: String, tone: Int) -> String {
        guard (1...5).contains(tone), let suffix = Unicode.Scalar(0x1f3fa + tone) else { return original }
        let scalars = original.unicodeScalars
        let bases = scalars.filter { $0.properties.isEmojiModifierBase && !(original == "🧑‍🤝‍🧑" && $0 == "🤝") }
        guard (1...2).contains(bases.count), !scalars.contains(where: { $0.properties.isEmojiModifier }) else { return original }
        var text = ""
        for scalar in scalars {
            if scalar == "\u{fe0f}", text.unicodeScalars.last == suffix { continue }
            text.unicodeScalars.append(scalar)
            if bases.contains(scalar) { text.unicodeScalars.append(suffix) }
        }
        return text
    }
}
