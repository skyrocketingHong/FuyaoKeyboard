import Foundation
import Testing
@testable import KeyboardCore

@Test func missingModelDoesNotInventCandidates() async throws {
    let store = ModelStore(root: URL.temporaryDirectory.appending(path: UUID().uuidString))
    await #expect(throws: ModelFailure.noModel) {
        try await store.predict(context: "", code: "ni", words: [])
    }
}

@Test(.enabled(if: ProcessInfo.processInfo.environment["FUYAO_TEST_MODEL"] != nil))
func checkCoreMLPackage() async throws {
    let zip = try #require(ProcessInfo.processInfo.environment["FUYAO_TEST_MODEL"])
    let root = URL.temporaryDirectory.appending(path: UUID().uuidString)
    defer { try? FileManager.default.removeItem(at: root) }
    let store = ModelStore(root: root)
    try await store.install(from: URL(filePath: zip))
    let info = try #require(await store.information)
    #expect([4, 5, 6].contains(info.format) && info.bytes > 0)
    if info.format >= 5 {
        #expect(info.modelVersion != nil)
        let baseline = [Candidate(index: 7, text: "今晚一切"), Candidate(index: 9, text: "今晚")]
        let plain = try await store.predict(context: "请问", code: "jwyqcf", words: baseline)
        #expect(Set(plain.map(\.index)) == [7, 9])
        let ranked = try await store.predict(context: String(repeating: "本地输入测试", count: 30),
                                             code: "jwyqcf", words: baseline, fullPinyin: true)
        #expect(Set(baseline.map(\.index)).isSubset(of: Set(ranked.map(\.index))))
        if ProcessInfo.processInfo.environment["FUYAO_TEST_V6_PATHS"] == "1" {
            for phrase in ["今晚一起吃饭", "今晚一起出发"] {
                #expect(ranked.contains { $0.isModelPath && $0.text == phrase })
            }
            #expect(ranked.first?.index == 7)
        }
    }
    let words = [Candidate(index: 7, text: "你好"), Candidate(index: 8, text: "你")]
    let results = try await store.predict(context: "今天", code: "nihao", words: words)
    #expect(Set(results.map(\.index)) == [7, 8])
    let next = try await store.predict(context: "我们", code: "", words: [])
    #expect(!next.isEmpty && next.allSatisfy { $0.index < 0 })
    await store.unload()
    let reloaded = try await store.predict(context: "今天", code: "nihao", words: words)
    #expect(reloaded == results)
    let shared = ["今天一起吃饭", "今天一起出发", "今天", "今晚一起吃饭", "今晚一起出发"]
        .enumerated().map { Candidate(index: $0, text: $1) }
    let session = UUID()
    for context in ["今天", "今天", "今天好", "昨天", ""] {
        let warm = try await store.predict(context: context, code: "jt", words: shared, session: session)
        let fresh = ModelStore(root: root)
        let cold = try await fresh.predict(context: context, code: "jt", words: shared)
        #expect(warm == cold)
        await fresh.unload()
    }
    await store.endSession(session)
    let cancelled = Task {
        withUnsafeCurrentTask { $0?.cancel() }
        return try await store.predict(context: "我们", code: "", words: [])
    }
    await #expect(throws: CancellationError.self) { try await cancelled.value }
    await #expect(throws: (any Error).self) { try await store.install(from: root.appending(path: "active.json")) }
    #expect(await store.installed)
}
