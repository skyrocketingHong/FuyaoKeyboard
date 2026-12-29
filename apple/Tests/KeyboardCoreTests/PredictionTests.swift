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
    #expect(info.format == 4 && info.bytes > 0)
    let words = [Candidate(index: 7, text: "你好"), Candidate(index: 8, text: "你")]
    let results = try await store.predict(context: "今天", code: "nihao", words: words)
    #expect(Set(results.map(\.index)) == [7, 8])
    let next = try await store.predict(context: "我们", code: "", words: [])
    #expect(!next.isEmpty && next.allSatisfy { $0.index < 0 })
    await store.unload()
    let reloaded = try await store.predict(context: "今天", code: "nihao", words: words)
    #expect(reloaded == results)
    let cancelled = Task {
        withUnsafeCurrentTask { $0?.cancel() }
        return try await store.predict(context: "我们", code: "", words: [])
    }
    await #expect(throws: CancellationError.self) { try await cancelled.value }
    await #expect(throws: (any Error).self) { try await store.install(from: root.appending(path: "active.json")) }
    #expect(await store.installed)
}
