import CoreGraphics
import Foundation
import Testing
@testable import KeyboardCore

private let root = (0..<5).reduce(URL(fileURLWithPath: #filePath)) { value, _ in value.deletingLastPathComponent() }

private func catalog() throws -> KeyboardCatalog {
    try JSONDecoder().decode(KeyboardCatalog.self, from: Data(contentsOf: root.appending(path: "shared/KeyboardCatalog.json")))
}

@Test func inkTracksTheResolvedSelectionColor() {
    #expect(KeyboardContrast.useBlack(on: CGColor(gray: 1, alpha: 1)))
    #expect(!KeyboardContrast.useBlack(on: CGColor(gray: 0, alpha: 1)))
    #expect(KeyboardContrast.useBlack(on: CGColor(srgbRed: 0.61, green: 0.73, blue: 0.27, alpha: 1)))
    #expect(!KeyboardContrast.useBlack(on: CGColor(srgbRed: 0.18, green: 0.25, blue: 0.8, alpha: 1)))
}

@Test func indexedActionsMatchAndroid() throws {
    let table = try catalog()
    func mapping(_ value: String, _ mode: SwipeMode = .rich) -> Flick {
        table.flick(.key(value), mode: mode, english: false, literalReturn: true)
    }
    #expect(mapping("q").resolve(dx: 3, dy: -18, threshold: 18) == .key("1"))
    #expect(mapping("q").resolve(dx: 45, dy: -20, threshold: 18) == nil)
    #expect(mapping("q").down == .literal("\""))
    #expect(mapping("x").up == .literal("."))
    #expect(mapping(",").up == .literal("。"))
    #expect(mapping(",").down == .literal("?"))
    #expect(mapping("c").down == .copy)
    #expect(mapping("v").down == .paste)
    #expect(mapping("c", .down).down == .key("#"))
    #expect(mapping("c", .off).down == nil)
    #expect(table.popups["a"]?.prefix(4) == ["ā", "á", "ǎ", "à"])
    #expect(table.alternates("，").first == "，")
    #expect(table.flick(.shift, mode: .rich, english: false, literalReturn: true).up == .tab)
    #expect(table.flick(.enter, mode: .rich, english: false, literalReturn: true).up == nil)
    for (index, value) in "零壹贰叁肆伍陆柒捌玖".enumerated() {
        #expect(mapping(String(index)).up == .key(String(value)))
        #expect(mapping(String(index)).down == .key(String(Array("０１２３４５６７８９")[index])))
    }
    for field in [KeyField.text, .numbers, .email, .url] {
        for wide in [false, true] {
            for landscape in [false, true] {
                let layout = KeyboardLayout(field: field, wide: wide, landscape: landscape, globe: true, preferences: .init())
                let keys = layout.rows.flatMap { $0 }.map(\.action)
                #expect(keys.filter { $0 == .globe }.count == 1)
                for key in keys {
                    let flick = table.flick(key, mode: .rich, english: true, literalReturn: false)
                    for value in [flick.up?.text, flick.down?.text].compactMap({ $0 }) {
                        #expect(value.utf8.allSatisfy { $0 < 128 })
                    }
                }
            }
        }
    }
}

@Test func splitAndFloatingRetainKeys() throws {
    var settings = LayoutPreferences()
    settings.split = true
    let tablet = KeyboardLayout(field: .text, wide: true, landscape: false, globe: false, preferences: settings)
    #expect(tablet.rows.count == 5)
    #expect(tablet.rows[4].filter { $0.action == .space }.map(\.right) == [false, true])
    settings.languageKey = false
    let phone = KeyboardLayout(field: .text, wide: false, landscape: false, globe: false, preferences: settings)
    #expect(!phone.split)
    #expect(phone.rows.last?.map(\.action) == [.numbers, .symbols, .emoji, .key(","), .space, .enter])
    #expect(phone.rows.last?.first { $0.action == .space }?.weight == 4.5)
}

@Test func catalogPreservesGraphemesAndColumnAlignment() throws {
    let table = try catalog()
    #expect(table.symbols.count == 38)
    #expect(table.emoji.count == 9)
    let symbols = Set(table.symbols.flatMap(\.items))
    for sample in ["ｶﾞ", "ﾊﾟ", "きゃ", "ヴォ", "ㇷ\u{309A}", "ǚ", "ㄩ", "∰", "⅞", "㎏", "₿", "𝄞"] {
        #expect(symbols.contains(sample))
    }
    for rows in 2...6 {
        let grid = PickerGrid(groups: [["✓", "きゃ", "𝄞"]] + table.symbols.map(\.items), rows: rows)
        for (index, group) in table.symbols.enumerated() {
            let first = grid.starts[index + 1]
            #expect(first % rows == 0)
            #expect(grid.cells[first] == group.items.first)
            #expect(grid.category(at: first + group.items.count - 1) == index + 1)
        }
    }
    let emoji = table.emoji.flatMap(\.items)
    #expect(emoji.count == 1923)
    let raw = root.appending(path: "Android/app/src/main/res/raw")
    let keywords = try EmojiKeywords(aliases: String(contentsOf: raw.appending(path: "emoji_keywords.tsv"), encoding: .utf8),
                                     locales: String(contentsOf: raw.appending(path: "emoji_locales.tsv"), encoding: .utf8),
                                     language: "ja")
    for query in ["火箭", "huoj", "ROCKET", "huo jian", "ロケット"] {
        #expect(keywords.search(query, catalog: ["🚀", "🐒"]) == ["🚀"])
    }
    #expect(EmojiRelease.tinted("👍", tone: 3) == "👍🏽")
    #expect(EmojiRelease.tinted("🧑‍🤝‍🧑", tone: 3) == "🧑🏽‍🤝‍🧑🏽")
    #expect(EmojiRelease.tinted("🏳️‍🌈", tone: 3) == "🏳️‍🌈")
    #expect(EmojiRelease(data: Data("# emoji-test.txt\n#EOF".utf8), catalog: table) == nil)
}

@Test func verifiesUnicodeGroupAndScalarIntegrity() throws {
    let table = try catalog()
    let categories = ["Smileys & Emotion", "People & Body", "Animals & Nature", "Food & Drink",
                      "Travel & Places", "Activities", "Objects", "Symbols", "Flags"]
    var source = "# emoji-test.txt\n# Version: 18.0\n"
    for (index, group) in table.emoji.enumerated() {
        source += "# group: \(categories[index])\n"
        for item in group.items {
            let points = item.unicodeScalars.map { String(format: "%04X", $0.value) }.joined(separator: " ")
            source += "\(points) ; fully-qualified # \(item) E1.0 example\n"
        }
    }
    source += "# fully-qualified : 1923\n#EOF"
    let parsed = try #require(EmojiRelease(data: Data(source.utf8), catalog: table))
    #expect(parsed.groups.flatMap(\.items) == table.emoji.flatMap(\.items))
    for invalid in ["17.0", "bad"] {
        #expect(EmojiRelease(data: Data(source.replacingOccurrences(of: "18.0", with: invalid).utf8), catalog: table) == nil)
    }
    #expect(EmojiRelease(data: Data(source.replacingOccurrences(of: "1F600", with: "000D").utf8), catalog: table) == nil)
}

@Test func groupedCandidatesPreserveAbsoluteIndices() throws {
    let data = try Data(contentsOf: root.appending(path: "Android/app/src/main/res/raw/cjk_meta.bin"))
    #expect(HanIndex(data.dropLast()) == nil)
    let han = try #require(HanIndex(data))
    let words = ["后面", "侯", "候", "厚", "吼", "喉", "后", "🐒", "𠀀", "A", "侯", "123 #*", "1️⃣", "👨‍👩‍👧"]
        .enumerated().map { Candidate(index: $0.offset + 300, text: $0.element) }
    let strokes = han.filter(words, mode: .strokes)
    #expect(strokes.map(\.heading) == ["6", "7", "9", "10", "12", "?"])
    #expect(strokes[2].words.map(\.index) == [301, 303, 310])
    let groups = han.filter(words, mode: .radical)
    #expect(groups.last?.heading == "?")
    #expect(groups.first { $0.heading == "亻" }?.words.map(\.index) == [301, 302, 310])
    #expect(han.filter(words, mode: .emoji, prefix: "一").first?.words.map(\.index) == [307, 312, 313])
    #expect(han.filter(words, mode: .han, prefix: "丨┐一").first?.words.map(\.index) == [304, 305])
    #expect(han.filter(words, mode: .all, prefix: "丿丿").first?.words.map(\.index) == [300, 306])
}
