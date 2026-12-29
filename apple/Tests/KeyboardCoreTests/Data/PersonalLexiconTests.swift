// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import Testing
@testable import KeyboardCore

@Test func learningForgetsOldGenerations() throws {
    let vault = testVault()
    defer { try? FileManager.default.removeItem(at: vault.root) }
    let lexicon = PersonalLexicon(vault: vault)
    try lexicon.learn("示例", context: "测试", code: "shili")
    try lexicon.learn("验证码")
    let first = try vault.read(LexiconState.name, default: LexiconState())
    #expect(try lexicon.words() == ["示例": 1])
    #expect(try lexicon.matches(code: "shili", context: "") == ["示例"])
    #expect(try lexicon.matches(code: "", context: "测试") == ["示例"])
    let data = try first.packet.checkpoint()
    #expect(!String(decoding: data, as: UTF8.self).contains("shili"))
    #expect(try JSONDecoder().decode(LearningPacket.self, from: data).checkpoint() == data)
    try lexicon.forget("示例")
    var erased = try vault.read(LexiconState.name, default: LexiconState())
    try erased.merge(first.packet)
    #expect(erased.packet.terms.isEmpty)
    #expect(erased.packet.rows.isEmpty)
    try lexicon.learn("示例", code: "sl")
    var newer = try vault.read(LexiconState.name, default: LexiconState())
    try newer.merge(first.packet)
    try newer.merge(newer.packet)
    #expect(newer.packet.rows.count == 1)
    #expect(newer.source == first.source)
    #expect(try lexicon.matches(code: "sl", context: "") == ["示例"])
    try lexicon.clear()
    var clean = try vault.read(LexiconState.name, default: LexiconState())
    try clean.merge(newer.packet)
    #expect(clean.packet.terms.isEmpty)
    #expect(clean.clock > newer.clock)
}

@Test func checkpointMatchesAndroidFieldOrder() throws {
    var packet = LearningPacket()
    packet.ledger.receipts = [.init(key: .init(number: 1, source: String(repeating: "a", count: 32)),
                                     time: 1000, word: String(repeating: "a", count: 24), position: 1,
                                     memory: .init(epoch: .init()), prediction: false)]
    try packet.validate()
    let expected = #"{"format":2,"ledger":{"receipts":[{"key":{"number":1,"source":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"},"time":1000,"word":"aaaaaaaaaaaaaaaaaaaaaaaa","position":1,"memory":{"epoch":{}},"prediction":false}]},"terms":{},"versions":[],"language":"zh-Hans"}"#
    #expect(try packet.checkpoint() == Data(expected.utf8))
    var wrong = packet
    wrong.ledger.receipts?[0].position = 2
    #expect(throws: TransferError.conflict) { try packet.merge(wrong) }
}
