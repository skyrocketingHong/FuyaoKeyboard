// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import Testing
@testable import KeyboardCore

private let options = [Candidate(index: 7, text: "小车"), Candidate(index: 8, text: "校车")]

private func recordChoice(_ index: Int, _ model: PersonalRanking, reverse: Bool = false) throws {
    let pair = index.isMultiple(of: 2) ? ("校车", "小车") : ("花园", "画院")
    try model.selected(word: reverse ? pair.1 : pair.0, rival: reverse ? pair.0 : pair.1, corrected: nil)
}

@Test func repeatedWordsCannotFillTheThresholdAndFirstChoicesDoNotTrain() throws {
    let vault = testVault()
    defer { try? FileManager.default.removeItem(at: vault.root) }
    let model = PersonalRanking(vault: vault)
    for _ in 0..<20 { try recordChoice(0, model) }
    for _ in 0..<3 { try model.selected(word: "小车", rival: "小车", corrected: nil) }
    #expect(try model.summary().samples == 20)
    #expect(throws: TransferError.empty) { try model.train() }
    for index in 0..<12 { try recordChoice(index, model) }
    #expect(throws: TransferError.invalid) { try model.train() }
    #expect(try model.summary().versions == 0)
}

@Test func automaticFitRespectsConsentIdleCooldownAndRollback() throws {
    let vault = testVault()
    defer { try? FileManager.default.removeItem(at: vault.root) }
    let model = PersonalRanking(vault: vault)
    for index in 0..<8 { try recordChoice(index, model) }
    let now = Date.now
    #expect(throws: TransferError.access) { try model.fit(now: now, automatic: true) { false } }
    #expect(try !model.fit(now: now, automatic: true) { true })
    #expect(try model.fit(now: now.addingTimeInterval(60), automatic: true) { true })
    for index in 0..<10 { try recordChoice(index, model) }
    #expect(try !model.fit(now: now.addingTimeInterval(120), automatic: true) { true })
    #expect(try model.fit(now: now.addingTimeInterval(22_000), automatic: true) { true })
    try model.rollBack()
    #expect(try !model.fit(now: now.addingTimeInterval(50_000), automatic: true) { true })
    #expect(try model.summary().versions == 1)
}

@Test func trainOnlyOnImprovedHeldOutPairsAndRollBack() throws {
    let vault = testVault()
    defer { try? FileManager.default.removeItem(at: vault.root) }
    let model = PersonalRanking(vault: vault)
    for index in 0..<7 { try recordChoice(index, model) }
    #expect(throws: TransferError.empty) { try model.train() }
    try recordChoice(7, model)
    try model.train()
    #expect(try model.summary().versions == 1)
    #expect(try model.summary().validation == 4)
    #expect(try model.summary().correct == 4)
    #expect(try model.apply(to: options, code: "xc", context: "", includeHistory: false).first?.index == 8)
    #expect(throws: TransferError.empty) { try model.train() }
    for index in 0..<20 { try recordChoice(index, model) }
    try model.train()
    #expect(try model.summary().versions == 2)
    try model.rollBack()
    #expect(try model.summary().versions == 1)
    try model.forget("校车")
    #expect(try model.summary().versions == 0)
    #expect(try model.summary().samples == 14)
    #expect(try model.apply(to: options, code: "xc", context: "", includeHistory: false) == options)
    try model.clear()
    #expect(try model.summary().samples == 0)
}

@Test func rejectWorseModel() throws {
    let vault = testVault()
    defer { try? FileManager.default.removeItem(at: vault.root) }
    let model = PersonalRanking(vault: vault)
    for index in 0..<16 { try recordChoice(index, model) }
    for index in 0..<4 { try recordChoice(index, model, reverse: true) }
    #expect(throws: TransferError.invalid) { try model.train() }
    #expect(try model.summary().versions == 0)
}

@Test func keyCorrectionPrivacyAndHistorySuppression() throws {
    let vault = testVault()
    defer { try? FileManager.default.removeItem(at: vault.root) }
    let model = PersonalRanking(vault: vault)
    let candidates = [options[0], Candidate(index: -51, text: "校车", comment: "↺ c>x")]
    try model.selected(word: "校车", rival: nil, corrected: "unexpected")
    for _ in 0..<2 { try model.selected(word: "校车", rival: nil, corrected: "↺ c>x") }
    #expect(try model.summary().corrections == 2)
    #expect(try model.apply(to: candidates, code: "cc", context: "", includeHistory: false, keyLearning: false) == candidates)
    #expect(try model.apply(to: candidates, code: "cc", context: "", includeHistory: false, keyLearning: true).first?.index == -51)

    let path = vault.root.appending(path: "RimeUser/sync/demo")
    try FileManager.default.createDirectory(at: path, withIntermediateDirectories: true)
    let snapshot = "#@/db_name\tdemo\n#@/db_type\tuserdb\n校车\txiao che \tc=1\n小车\txiao che \tc=-1\n"
    try Data(snapshot.utf8).write(to: path.appending(path: "demo.userdb.txt"))
    try model.indexHistory()
    #expect(try model.apply(to: [], code: "xiaoche", context: "", includeHistory: false).isEmpty)
    #expect(try model.apply(to: [], code: "xiaoche", context: "", includeHistory: true).map(\.text) == ["校车"])
    try model.forget("校车")
    try model.indexHistory()
    #expect(try model.apply(to: [], code: "xiaoche", context: "", includeHistory: true).isEmpty)
    #expect(try model.apply(to: candidates, code: "cc", context: "", includeHistory: false, keyLearning: true) == candidates)
}
