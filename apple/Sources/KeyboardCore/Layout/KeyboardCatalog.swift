// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

public struct PickerGroup: Codable, Sendable {
    public let name: [String: String]
    public let mark: String
    public var items: [String]
    @MainActor public var title: String {
        let locale = InterfaceLanguage.current.locale(following: .current)
        return name[locale.language.languageCode?.identifier ?? "en"] ?? name["en"] ?? mark
    }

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

    private static func key(_ value: String) -> String {
        guard value.unicodeScalars.contains("\u{fe0f}") else { return value }
        return String(value.unicodeScalars.filter { $0 != "\u{fe0f}" })
    }

    public init(aliases: String, locales: String, language: String) {
        self.init(aliases: Data(aliases.utf8), locales: Data(locales.utf8), language: language)
    }

    private init(aliases: Data, locales: Data, language: String) {
        let tab = UInt8(ascii: "\t")
        let newline = UInt8(ascii: "\n")
        let carriageReturn = UInt8(ascii: "\r")
        for line in aliases.split(whereSeparator: { $0 == newline || $0 == carriageReturn }) {
            if Task.isCancelled { return }
            let parts = line.split(separator: tab, maxSplits: 1)
            guard parts.count == 2 else { continue }
            let tags = " " + String(decoding: parts[1], as: UTF8.self).lowercased()
            for key in String(decoding: parts[0], as: UTF8.self).split(separator: " ") {
                words[Self.key(String(key)), default: ""] += tags
            }
        }
        // Only decode the requested column of the mapped multilingual table.
        let rows = locales.split { $0 == newline || $0 == carriageReturn }
        guard let header = rows.first?.split(separator: tab).map({ String(decoding: $0, as: UTF8.self) }),
              let index = header.firstIndex(of: language) ?? header.firstIndex(of: "en") else { return }
        for row in rows.dropFirst() {
            if Task.isCancelled { return }
            let parts = row.split(separator: tab, maxSplits: index + 1, omittingEmptySubsequences: false)
            if index < parts.count {
                let key = String(decoding: parts[0], as: UTF8.self)
                words[key, default: ""] += " " + String(decoding: parts[index], as: UTF8.self).lowercased()
            }
        }
    }

    public static func load(language: String) -> Self {
        func resource(_ file: String) -> Data {
            guard let url = Bundle.main.url(forResource: file, withExtension: "tsv") else { return Data() }
            return (try? Data(contentsOf: url, options: .mappedIfSafe)) ?? Data()
        }
        return Self(aliases: resource("emoji_keywords"), locales: resource("emoji_locales"), language: language)
    }

    public func search(_ query: String, catalog: [String], names: [String: String] = [:]) -> [String] {
        let terms = query.lowercased().split(whereSeparator: \.isWhitespace)
        guard !terms.isEmpty else { return catalog }
        return catalog.filter { value in
            let tags = words[Self.key(value)] ?? ""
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
            guard !Task.isCancelled, line.utf8.count <= 1024 else { return nil }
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
