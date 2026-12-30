// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import Testing
@testable import KeyboardCore

private let shared = URL(filePath: #filePath)
    .deletingLastPathComponent().deletingLastPathComponent()
    .deletingLastPathComponent().deletingLastPathComponent().appending(path: "shared")

private func gateRows(_ file: String) throws -> [[String]] {
    try String(contentsOf: shared.appending(path: file), encoding: .utf8)
        .split(whereSeparator: \.isNewline)
        .map { try #require($0.split(separator: "\t").count == 3 ? $0.split(separator: "\t").map(String.init) : nil) }
}

private func testGraph(knowledge: KnowledgeLexicon? = nil) throws -> PinyinGraph {
    let table = try SearchWeights(Data(repeating: 0, count: SearchWeights.bytes))
    return try PinyinGraph(data: Data(contentsOf: shared.appending(path: "GateTerms.tsv")),
                           weights: table, knowledge: knowledge, experiment: true)
}

@Test func gateOnePaths() throws {
    let graph = try testGraph()
    var paths = [[String]](), grades = [[Int]]()
    for row in try gateRows("GateCases.tsv") {
        let expected = row[1].components(separatedBy: ",")
        let results = try graph.lookup(row[0]).prefix(expected.count)
        paths.append(results.map(\.text))
        grades.append(results.map(\.grade))
        #expect(paths.last == expected)
        #expect(grades.last == row[2].components(separatedBy: ",").compactMap(Int.init))
    }
    guard let report = ProcessInfo.processInfo.environment["FUYAO_GATE_REPORT"] else { return }
    let root = URL.temporaryDirectory.appending(path: UUID().uuidString)
    try FileManager.default.createDirectory(at: root, withIntermediateDirectories: false)
    defer { try? FileManager.default.removeItem(at: root) }
    let tokens = try #require(ProcessInfo.processInfo.environment["FUYAO_GATE_TOKENS"])
    let sounds = try #require(ProcessInfo.processInfo.environment["FUYAO_GATE_SYLLABLES"])
    for name in ["vocabulary.json", "costs.json"] {
        try FileManager.default.copyItem(at: URL(filePath: tokens).appending(path: name), to: root.appending(path: name))
    }
    try FileManager.default.copyItem(at: URL(filePath: sounds), to: root.appending(path: "syllables.json"))
    let codec = try HybridCodec(folder: root)
    var features = [String]()
    for row in try gateRows("GateFeatures.tsv") {
        let native = Candidate(index: 0, text: row[1])
        let candidate = Candidate(index: -1000, text: row[2])
        let path = PinyinGraph.Match(text: row[2], frequency: 2000, cost: 1, abbreviated: false)
        let packed = codec.pack([2], row[0], [native, candidate], [-3.25, -1.25], native: [native], paths: [path])
        #expect(packed.count == 1120)
        let payload = packed.map { Int16($0).littleEndian }.withUnsafeBytes { Data($0) }
        features.append(payload.transferDigest)
    }
    let object: [String: Any] = ["paths": paths, "grades": grades, "features": features]
    try JSONSerialization.data(withJSONObject: object, options: [.sortedKeys]).write(to: URL(filePath: report), options: .atomic)
}

@Test func partialAndOmittedSyllablesAreNotInTheNextPrefix() throws {
    let graph = try testGraph()
    #expect(try graph.lookup("fuyaojianpa").contains { $0.text == "扶摇键盘" && $0.grade == 2 })
    #expect(try graph.lookup("fuyaojian").contains { $0.text == "扶摇键盘" && $0.grade == 4 })
    #expect(try graph.lookup("fuyaojianpan").first?.grade == 0)
    #expect(try graph.lookup("wdn").allSatisfy { $0.singles <= 3 })
    #expect(try graph.lookup("wdnw").allSatisfy { $0.singles <= 3 && $0.text != "我等你我" })
    #expect(throws: ModelFailure.invalidOutput) { try graph.lookup("wdn", query: [.nan]) }
}

@Test(.enabled(if: ProcessInfo.processInfo.environment["FUYAO_TEST_KNOWLEDGE"] != nil))
func signedKnowledgeRoundTrip() throws {
    let url = URL(filePath: try #require(ProcessInfo.processInfo.environment["FUYAO_TEST_KNOWLEDGE"]))
    let root = URL.temporaryDirectory.appending(path: UUID().uuidString)
    defer { try? FileManager.default.removeItem(at: root) }
    let sha = try Data(contentsOf: url.deletingLastPathComponent().appending(path: "publisher.der")).transferDigest
    let store = KnowledgeStore(root: root, trusted: sha)
    try store.install(url)
    let graph = try testGraph(knowledge: store.load(#require(store.current)))
    for (raw, word) in [("USB3.0jiekou", "USB3.0接口"), ("5Gwangluo", "5G网络"),
                        ("3Ddayin", "3D打印"), ("AImoxing", "AI模型"), ("qxjz", "情绪价值"),
                        ("dzzc", "电子榨菜"), ("scg", "松弛感"), ("rgznt", "人工智能体"), ("dmt", "多模态")] {
        let result = try graph.lookup(raw)
        #expect(result.contains { $0.text == word }, "\(raw): \(word)")
    }
}

@Test func onlyAConfidentDirectAbbreviationMayBecomeFirst() {
    let first = Candidate(index: 0, text: "今晚一切")
    let candidate = Candidate(index: -1000, text: "今晚一起吃饭")
    func passes(_ grade: Int, context: String = "餐厅", margin: Double = 1.9,
                mixed: Bool = false, enhanced: Bool = true, accepted: Bool = true) -> Bool {
        let path = PinyinGraph.Match(text: candidate.text, frequency: 1, cost: 1,
                                     abbreviated: true, completion: grade)
        return KeyboardModel.canPromote(first: first, candidate: candidate, path: path, context: context, mixed: mixed,
                                        enhanced: enhanced, lexical: false, score: -4, margin: margin,
                                        accepted: accepted, boundary: 1)
    }
    #expect(passes(1))
    #expect(!passes(1, context: ""))
    #expect(!passes(1, margin: 1.75))
    #expect(!passes(1, enhanced: false))
    #expect(!passes(1, accepted: false))
    #expect(!passes(1, mixed: true))
    for alternative in 2...4 { #expect(!passes(alternative, margin: 100)) }
}

@Test(.enabled(if: ProcessInfo.processInfo.environment["FUYAO_TEST_KNOWLEDGE"] != nil &&
                   ProcessInfo.processInfo.environment["FUYAO_TEST_MODEL"] != nil))
func modelUsesNewlySignedWordsAcrossActiveSessions() async throws {
    let knowledge = URL(filePath: try #require(ProcessInfo.processInfo.environment["FUYAO_TEST_KNOWLEDGE"]))
    let model = URL(filePath: try #require(ProcessInfo.processInfo.environment["FUYAO_TEST_MODEL"]))
    let root = URL.temporaryDirectory.appending(path: UUID().uuidString)
    defer { try? FileManager.default.removeItem(at: root) }
    let sha = try Data(contentsOf: knowledge.deletingLastPathComponent().appending(path: "publisher.der")).transferDigest
    let store = ModelStore(root: root, publisher: sha)
    try await store.install(from: model)
    guard await store.information?.format == 6 else { return }
    let session = UUID()
    let first = Candidate(index: 7, text: "USB3.0")
    let raw = "USB3.0jiekou"
    let cold = try await store.predict(context: "使用", code: raw, words: [first], fullPinyin: true, session: session)
    #expect(cold == [first])
    let manager = ModelStore(root: root, publisher: sha)
    try await manager.install(from: knowledge)
    let warm = try await store.predict(context: "使用", code: raw, words: [first], fullPinyin: true, session: session)
    #expect(warm.first == first)
    #expect(warm.contains { $0.text == "USB3.0接口" && $0.isModelPath })
    await store.endSession(session)
}
