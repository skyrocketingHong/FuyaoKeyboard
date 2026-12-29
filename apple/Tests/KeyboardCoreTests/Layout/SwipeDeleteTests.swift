// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import Testing
@testable import KeyboardCore

private let sentence = "See you Friday after work"

private func plan(_ text: String, _ unit: SwipeDeleteRange.Unit = .word) throws -> SwipeDeleteRange {
    let snapshot = try #require(SwipeDeleteRange.Snapshot(before: text))
    return try #require(SwipeDeleteRange(snapshot, unit: unit))
}

@Test func swipeDeleteStepsAreReversibleAndBounded() throws {
    let range = try plan(sentence)
    #expect(range.unit.inwardDistance(dx: -44, dy: 4, keyOnLeft: false, active: false) == 44)
    #expect(range.unit.inwardDistance(dx: 44, dy: 4, keyOnLeft: true, active: false) == 44)
    #expect(range.unit.inwardDistance(dx: 44, dy: 4, keyOnLeft: false, active: false) == nil)
    #expect(range.unit.inwardDistance(dx: -30, dy: 50, keyOnLeft: false, active: false) == nil)
    #expect(range.unit.inwardDistance(dx: 5, dy: 4, keyOnLeft: false, active: true) == 0)
    #expect(range.limit == 5)
    #expect(range.unit.steps(at: 11, limit: 5) == 0)
    #expect(range.unit.steps(at: 12, limit: 5) == 1)
    for (distance, suffix) in [(44.0, " work"), (88, " after work"), (132, " Friday after work"),
                               (88, " after work"), (0, ""), (800, sentence)] {
        #expect(range.text(at: range.unit.steps(at: distance, limit: range.limit)) == suffix)
    }
    #expect(SwipeDeleteRange.Unit.character.steps(at: 20, limit: 5) == 2)
    #expect(try plan("nihao", .composition).limit == 1)
}

@Test func swipeDeleteKeepsGraphemesSeparatorsAndParagraphs() throws {
    func expectUnits(_ units: [String], _ unit: SwipeDeleteRange.Unit = .word) throws {
        let range = try plan(units.joined(), unit)
        #expect(range.limit == units.count)
        for step in 1...units.count { #expect(range.text(at: step) == units.suffix(step).joined()) }
    }
    try expectUnits(["Hello", ",", "  world", "!", "   "])
    try expectUnits(["第一", "，", "第二", "。", "\r\n", "  Next", " 3.14"])
    try expectUnits(["你", "好", " ", "a", "b", "\r\n"], .character)
    for unit in [SwipeDeleteRange.Unit.character, .word] {
        try expectUnits(["👨‍👩‍👧‍👦", "🇨🇳", "2️⃣", "👍🏽", "e\u{301}"], unit)
    }
    let partial = try plan(String(repeating: "a", count: 1000) + " work")
    #expect(partial.limit == 1)
    #expect(partial.text(at: 1) == " work")
    #expect(try plan("今天下午我们一起去西湖散步").text(at: 1) == "散步")
}

@Test func swipeDeleteRejectsSensitiveSelectedAndBrokenText() throws {
    let id = UUID()
    for text in ["", "密码 123456", "123456", "secret", "abc\u{FFFD}", "x\u{200D}"] {
        let snapshot = try #require(SwipeDeleteRange.Snapshot(document: id, before: text))
        #expect(SwipeDeleteRange(snapshot, unit: .word) == nil)
    }
    #expect(SwipeDeleteRange.Snapshot(before: "hello", selected: "X") == nil)
    for (before, after) in [("a", "\u{301}"), ("👍", "🏽"), ("👩‍", "💻"), ("🇨", "🇳"), ("\r", "\n")] {
        #expect(SwipeDeleteRange.Snapshot(before: before, after: after) == nil)
    }
    #expect(SwipeDeleteRange.Snapshot(before: "e" + String(repeating: "\u{301}", count: 5000)) == nil)
}

@MainActor @Test func swipeDeleteRechecksTheDocumentAndDoesNotRetryWrites() async throws {
    let id = UUID()
    var before = sentence
    var after = "!"
    var document = id
    var writes = 0
    func read() -> SwipeDeleteRange.Snapshot? {
        .init(document: document, before: before, after: after)
    }
    func delete() { writes += 1; before.removeLast() }
    let snapshot = try #require(read())
    let range = try #require(SwipeDeleteRange(snapshot, unit: .word))
    #expect(await !range.commit(steps: 0, read: read, deleteBackward: delete))
    document = UUID()
    #expect(await !range.commit(steps: 1, read: read, deleteBackward: delete))
    document = id
    after = "?"
    #expect(await !range.commit(steps: 1, read: read, deleteBackward: delete))
    after = "!"
    #expect(writes == 0)
    #expect(await range.commit(steps: 2, read: read, deleteBackward: delete))
    #expect(before == "See you Friday")
    #expect(writes == " after work".count)
    #expect(await !range.commit(steps: 1, read: read, deleteBackward: delete))
    #expect(before == "See you Friday")
    before = sentence
    writes = 0
    #expect(await !range.commit(steps: 2, read: read) { writes += 1 })
    #expect(writes == 1)
    writes = 0
    #expect(await !range.commit(steps: 2, read: read) { delete(); after = "changed" })
    #expect(writes == 1)
}

@MainActor @Test func swipeDeleteHandlesWindowedAndDelayedContext() async throws {
    let id = UUID()
    var text = sentence
    var stale: String?
    func read() -> SwipeDeleteRange.Snapshot? {
        defer { stale = nil }
        return .init(document: id, before: String((stale ?? text).suffix(14)))
    }
    let start = try #require(read())
    let range = try #require(SwipeDeleteRange(start, unit: .word))
    #expect(await range.commit(steps: 1, read: read) {
        stale = text
        text.removeLast()
    })
    #expect(text == "See you Friday after")
    text = sentence
    let cancelled = Task { @MainActor in
        withUnsafeCurrentTask { $0?.cancel() }
        return await range.commit(steps: 1, read: read) { text.removeLast() }
    }
    #expect(await !cancelled.value)
    #expect(text == sentence)
}

@Test func swipeDeletePreservesLegacyLayoutPreferences() throws {
    let domain = "org.example.swipe-delete." + UUID().uuidString
    let defaults = try #require(UserDefaults(suiteName: domain))
    defer { defaults.removePersistentDomain(forName: domain) }
    var settings = LayoutPreferences()
    settings.split = true
    settings.holdDelay = 650
    settings.save(to: defaults)
    let saved = try #require(defaults.data(forKey: "mobileLayout.v1"))
    #expect(!String(decoding: saved, as: UTF8.self).contains("deleteByWord"))
    var loaded = LayoutPreferences.load(from: defaults)
    #expect(loaded.swipeDeleteByWord && loaded.split && loaded.holdDelay == 650)
    loaded.swipeDeleteByWord = false
    loaded.save(to: defaults)
    #expect(LayoutPreferences.load(from: defaults) == loaded)
}
