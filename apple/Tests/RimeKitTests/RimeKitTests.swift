import Foundation
import Testing
import RimeKit

@MainActor
@Test func deployedRimeSessions() async throws {
    let engine = RimeEngine.shared
    let files = FileManager.default
    let root = files.temporaryDirectory.appending(path: UUID().uuidString)
    let shared = root.appending(path: "Shared")
    let user = root.appending(path: "User")
    try files.createDirectory(at: root, withIntermediateDirectories: true)
    defer {
        engine.stop()
        try? files.removeItem(at: root)
    }
    try files.copyItem(at: #require(Bundle.module.url(forResource: "Fixtures", withExtension: nil)), to: shared)
    try files.copyItem(at: RimeEngine.openCCDirectory, to: shared.appending(path: "opencc"))
    let scripts = RimeEngine.scriptDirectory
    #expect(files.fileExists(atPath: scripts.appending(path: "fuyao_radical.lua").path))
    #expect(!files.fileExists(atPath: scripts.appending(path: "calc_translator.lua").path))
    try files.copyItem(at: scripts, to: shared.appending(path: "lua"))
    let deployment = root.appending(path: "Deploy")
    let list = try await engine.deployAsync(shared: shared, user: deployment)
    #expect(list.map(\.id) == ["fuyao_test"])
    try files.moveItem(at: deployment.appending(path: "build"), to: shared.appending(path: "build"))
    try engine.start(shared: shared, user: user)
    let first = try engine.makeSession()
    let other = try engine.makeSession()
    #expect(first.schemas == list)
    #expect(!first.selectSchema("missing"))
    #expect(first.selectSchema("fuyao_test"))
    func type(_ text: String) {
        for code in text.utf8 { first.process(key: Int32(code)) }
    }
    type("ni")
    try engine.start(shared: shared, user: user)
    #expect(first.rawInput == "ni")
    first.setCaret(1)
    #expect(first.state().cursorUTF16 == 1)
    first.setCaret(2)
    #expect(other.state().preedit.isEmpty)
    #expect(first.state().candidates.map(\.text) == ["你", "拟"])
    #expect(first.changePage(backward: false))
    #expect(first.state().candidates.map(\.index) == [2, 3])
    #expect(first.select(index: 2))
    #expect(first.takeCommit() == "泥")
    #expect(first.takeCommit() == nil)
    type("ni")
    first.process(key: 0xff08)
    #expect(first.rawInput == "n")
    first.clear()
    #expect(first.state().preedit.isEmpty)
    type("ni")
    #expect(first.process(key: 50))
    #expect(first.takeCommit() == "拟")
    type("lua")
    #expect(first.state().candidates.first?.text == "验证")
    first.clear()
    first.setOption("simplification", enabled: true)
    type("guo")
    #expect(first.state().candidates.first?.text == "国")
    first.clear()
    first.setOption("ascii_mode", enabled: true)
    #expect(first.option("ascii_mode"))
    // ASCII mode leaves ordinary printable keys to the client for direct insertion.
    #expect(!first.process(key: 97))
    #expect(first.takeCommit() == nil)
    #expect(!files.fileExists(atPath: user.path))
    #expect(throws: RimeError.unavailable) { try engine.syncUserData() }
    try engine.start(shared: shared, user: user, learningEnabled: true)
    let installation = user.appending(path: "installation.yaml")
    let receipt = try String(contentsOf: installation, encoding: .utf8)
    #expect(receipt.contains("installation_id:"))
    let replacement = try engine.makeSession()
    #expect(replacement.isValid)
    #expect(!first.isValid)
    #expect(!first.process(key: 110))
    first.close()
    #expect(replacement.process(key: 110))
    #expect(replacement.process(key: 105))
    #expect(replacement.select(index: 0))
    #expect(replacement.takeCommit() == "你")
    try engine.syncUserData()
    #expect(!replacement.isValid)
    #expect(files.fileExists(atPath: user.appending(path: "sync").path))
    engine.stop()
    try engine.start(shared: shared, user: user, learningEnabled: true)
    #expect(try String(contentsOf: installation, encoding: .utf8) == receipt)
}

@Test func preeditCaretConvertsOnlyWholeCharacters() {
    let text = "汉🧑🏾‍🚀a"
    let end = "汉🧑🏾‍🚀"
    #expect(RimeState(preedit: text, cursorByteOffset: 0).cursorUTF16 == 0)
    #expect(RimeState(preedit: text, cursorByteOffset: 3).cursorUTF16 == 1)
    #expect(RimeState(preedit: text, cursorByteOffset: end.utf8.count).cursorUTF16 == end.utf16.count)
    for invalid in [-1, 1, 7, text.utf8.count + 1] {
        #expect(RimeState(preedit: text, cursorByteOffset: invalid).cursorUTF16 == text.utf16.count)
    }
}
