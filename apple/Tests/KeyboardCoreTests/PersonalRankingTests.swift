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
    #expect(try model.apply(to: options, code: "xc", context: "", includeHistory: false) == options)
    let pinned = Candidate(index: 6, text: "小陈", comment: "置顶")
    let ordered = try model.apply(to: [pinned] + options, code: "xc", context: "", includeHistory: false)
    #expect(ordered == [pinned, options[1], options[0]])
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
    #expect(try model.apply(to: candidates, code: "cc", context: "", includeHistory: false, keyLearning: true) == candidates)
    let first = Candidate(index: 0, text: "乘车")
    let sorted = try model.apply(to: [first] + candidates, code: "cc", context: "", includeHistory: false, keyLearning: true)
    #expect(sorted == [first, candidates[1], candidates[0]])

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

@Test func legacyEvidenceStaysReadableWithoutSeedingNewTraining() throws {
    struct StoredVersion: Codable {
        var weights: [String: Double]
        var trainedThrough: Int
        var validation: Int
        var correct: Int
    }
    struct LegacyTrial: Codable {
        let selected: String
        let rival: String
    }
    struct LegacyRanking: Codable {
        var trials = [LegacyTrial]()
        var total = 0
        var corrections = [String: Int]()
        var history = [String: [String]]()
        var versions = [StoredVersion]()
        var forgotten = [String]()
        var firstChoices = [String]()
    }
    let vault = testVault()
    defer { try? FileManager.default.removeItem(at: vault.root) }
    let model = PersonalRanking(vault: vault)
    var old = LegacyRanking()
    let rival = String(Data("小车".utf8).transferDigest.prefix(24))
    old.firstChoices = Array(repeating: rival, count: 4)
    old.trials = (0..<16).map { LegacyTrial(selected: "past\($0 % 2)", rival: rival) }
    old.total = old.trials.count
    old.versions = [StoredVersion(weights: ["old": 1], trainedThrough: 12, validation: 4, correct: 4)]
    try vault.locked { try vault.save(old, name: "ranking.v1") }

    #expect(try model.summary().samples == 0)
    #expect(try model.summary().versions == 1)
    #expect(throws: TransferError.empty) { try model.train() }
    for index in 0..<8 { try recordChoice(index, model) }
    try model.train()
    let state = try vault.read("ranking.v1", default: LegacyRanking())
    #expect(state.versions.count == 2)
    #expect(state.versions.first?.weights["old"] == 1 && state.versions.last?.weights["old"] == nil)
    #expect(state.firstChoices == old.firstChoices)
    #expect(try model.summary().samples == 8)
    try model.rollBack()
    #expect(try model.summary().versions == 1)
}

@Test func personalNetworkDisambiguatesContextsAndDecaysOverTime() throws {
    let left = String(repeating: "a", count: 24)
    let right = String(repeating: "1", count: 24)
    let key = String(repeating: "7", count: 24)
    let samples: [PersonalNetwork.Sample] = (0..<400).map { index in
        let odd = index.isMultiple(of: 2)
        return .init(selected: odd ? "a" : "b", rival: odd ? "b" : "a", context: odd ? left : right,
                     spelling: key, recency: 1)
    }
    let net = try PersonalNetwork.fit(samples, weights: [:], allowed: { true })
    #expect(net.score("a", context: left, spelling: key) > 0)
    #expect(net.score("a", context: right, spelling: key) < 0)
    #expect(net.score("other", context: right, spelling: key) == 0)
    #expect(throws: TransferError.access) {
        try PersonalNetwork.fit(samples, weights: [:], allowed: { false })
    }
    let now = Date.now
    #expect(PersonalNetwork.decay(now, now: now) == 1)
    #expect(PersonalNetwork.decay(now.addingTimeInterval(-45 * 86_400), now: now) < 0.37)
}

@Test func rankingKeepsOnlyDigestsAndSkipsSensitiveEvidence() throws {
    let vault = testVault()
    defer { try? FileManager.default.removeItem(at: vault.root) }
    let model = PersonalRanking(vault: vault)
    try model.selected(word: "测试", rival: "测试新词", corrected: nil, context: "验证码", code: "cs")
    try model.selected(word: "密码", rival: "密麻", corrected: nil, code: "mima")
    try model.selected(word: "5G网络", rival: "五个网络", corrected: nil, context: "测试", code: "5Gwangluo")
    #expect(try model.summary().samples == 1)
    struct Sample: Decodable { let context: String; let spelling: String }
    struct Record: Decodable { var trials: [Sample] = [] }
    let record = try vault.read("ranking.v1", default: Record())
    let trial = try #require(record.trials.first)
    #expect(trial.context.count == 24 && trial.spelling.count == 24)
    #expect(trial.context == Data("测试".utf8).transferDigest.prefix(24))
}

@Test func validatedNetworkIsStoredOnlyUntilErasure() throws {
    struct Trial: Codable {
        let selected: String
        let rival: String
        let isolated: Bool
        let context: String
        let spelling: String
    }
    struct Version: Codable { let network: PersonalNetwork? }
    struct Store: Codable {
        var trials = [Trial]()
        var total = 0
        var corrections = [String: Int]()
        var history = [String: [String]]()
        var versions = [Version]()
        var forgotten = Set<String>()
    }
    let vault = testVault()
    defer { try? FileManager.default.removeItem(at: vault.root) }
    let model = PersonalRanking(vault: vault)
    let words = ["校车", "小车"].map { String(Data($0.utf8).transferDigest.prefix(24)) }
    var state = Store()
    for i in 0..<500 {
        let choice = i % 2
        let signal = String(repeating: choice == 0 ? "a" : "1", count: 24)
        state.trials.append(Trial(selected: words[choice], rival: words[1 - choice], isolated: true,
                                  context: signal, spelling: String(repeating: "7", count: 24)))
    }
    state.total = state.trials.count
    try vault.locked { try vault.save(state, name: "ranking.v1") }
    try model.train()
    let saved = try vault.read("ranking.v1", default: Store())
    #expect(saved.versions.last?.network != nil)
    #expect(try model.summary().correct == 100)
    try model.forget("小车")
    #expect(try model.summary().versions == 0)
}
