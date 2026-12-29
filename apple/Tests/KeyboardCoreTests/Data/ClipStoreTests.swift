// SPDX-License-Identifier: LGPL-2.1-or-later
import CryptoKit
import Foundation
import Testing
@testable import KeyboardCore

func testVault() -> DataVault {
    DataVault(root: URL.temporaryDirectory.appending(path: UUID().uuidString),
              testingKey: SymmetricKey(size: .bits256))
}

@Test func clipboardPrivacy() throws {
    let vault = testVault()
    defer { try? FileManager.default.removeItem(at: vault.root) }
    let store = ClipStore(vault: vault)
    let secret = try store.add("验证码 001234")
    #expect(secret.masked != secret.text)
    #expect(secret.segments.isEmpty)
    #expect(secret.tokens.isEmpty)
    #expect(secret.joined([0]) == "")
    #expect(throws: TransferError.sensitive) { try store.savePhrase(secret) }
    try store.edit(secret, text: "example")
    let edited = try #require(store.entries().first)
    #expect(edited.sensitive)
    #expect(throws: TransferError.conflict) { try store.remove(secret) }
    let reader = ClipStore(vault: vault, writable: false)
    #expect(throws: TransferError.access) { try reader.remove(edited) }
    let raw = try Data(contentsOf: vault.root.appending(path: "Personal/history"))
    #expect(raw.range(of: Data("example".utf8)) == nil)
    try store.remove(edited)
}

@Test func offlineTokensAndPhrases() throws {
    let vault = testVault()
    defer { try? FileManager.default.removeItem(at: vault.root) }
    let store = ClipStore(vault: vault)
    let item = try store.add("  hello\nworld  https://example.org/0012  🧑🏾‍🚀")
    #expect(item.tokens == ["hello", "world", "https://example.org/0012", "🧑🏾‍🚀"])
    #expect(item.joined([1, 0]) == "hello\nworld")
    #expect(item.joined([0, 2]) == "hellohttps://example.org/0012")
    #expect(item.joined([0, 1, 2, 3]) == item.text)
    let longAddress = "https://example.org/" + String(repeating: "abcd", count: 120)
    let segments = ClipEntry(text: "first\n" + longAddress + "  last").segments
    #expect(segments.count == 3)
    #expect(segments.joined([1]) == longAddress)
    #expect(segments.joined([2, 1]) == longAddress + "  last")
    #expect(segments.joined([2, 0]) == "firstlast")
    try store.savePhrase(item)
    try store.savePhrase(item)
    try store.setPinned(true, for: item)
    try store.add("later")
    #expect(try store.entries().first?.pinned == true)
    try store.remove(store.entries())
    #expect(try store.entries().isEmpty)
    #expect(try store.entries(phrases: true).map(\.text) == [item.text])
}

@Test func segmentationRespectsWholeGraphemesAndCrossPageWhitespace() {
    for symbol in ["1️⃣", "©️", "✋🏾", "🧑🏾‍🚀", "🇨🇳", "e\u{301}"] {
        let text = ClipEntry(text: "  " + symbol + " 啦")
        #expect(text.segments.first == Substring(symbol))
    }
    let mixed = ClipEntry(text: "🇨🇳🇭🇰 啦 123.45  test@example.org  ")
    #expect(mixed.tokens == ["🇨🇳", "🇭🇰", "啦", "123.45", "test@example.org"])
    let text = String(repeating: "word ", count: 512) + "last\n✋🏾"
    let words = ClipEntry(text: text).segments
    #expect(words.count == 514)
    #expect(words.joined([513, 512, 511]) == "word last\n✋🏾")
    #expect(words.joined([513, 0]) == "word✋🏾")
    #expect(words.joined(Set(words.indices)) == text)
    #expect(ClipEntry(text: String(repeating: "a", count: 16_000)).segments.count == 1)
    for value in ["OTPไทย", "验证码", "oNe-Time", "SeCrEt", "口令", "  001234  "] {
        #expect(ClipEntry(text: value).sensitive)
        #expect(ClipEntry(text: value).segments.isEmpty)
    }
    #expect(!ClipEntry(text: "spin tokenized notebook").sensitive)
}
