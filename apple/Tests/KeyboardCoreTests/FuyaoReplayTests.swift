import Foundation
import RimeKit
import Testing
@testable import KeyboardCore

extension EngineTests {
    /// Optional local replay. Only the temporary deployment receives the T9 patch.
    @MainActor
    @Test(.enabled(if: ProcessInfo.processInfo.environment["FUYAO_TEST_RIME"] != nil))
    func fullSchemeReplay() async throws {
        let path = try #require(ProcessInfo.processInfo.environment["FUYAO_TEST_RIME"])
        let id = UUID().uuidString
        let root = URL.temporaryDirectory.appending(path: id)
        let settings = try #require(UserDefaults(suiteName: id))
        settings.set("traditional", forKey: "predictionMode")
        defer {
            RimeEngine.shared.stop()
            settings.removePersistentDomain(forName: id)
            try? FileManager.default.removeItem(at: root)
        }
        let store = SchemeStore(root: root.appending(path: "Schemes"))
        try await store.install(URL(filePath: path))
        let first = try #require(store.active)
        if !first.schemas.contains(where: { $0.id == "t9" }) {
            let yaml = try store.yaml("default.custom.yaml")
            let patched = yaml.replacingOccurrences(of: "# - schema: t9", with: "- schema: t9")
            try #require(patched != yaml)
            try await store.save("default.custom.yaml", text: patched, in: first.id)
        }
        let session = InputSession(fullAccess: false, sensitive: false, remote: false, clientID: nil,
                                   defaults: settings, root: root, source: { store.activeURL })
        var received = [String]()
        session.onCommit = { received.append($0); return true }
        for (id, text) in [("fuyao_rime", "nihao"), ("double_pinyin_flypy", "nihc"), ("t9", "64426")] {
            try #require(session.schemas[id] != nil)
            session.switchSchema(id)
            for key in text.utf8 { #expect(session.key(Int32(key))) }
            let primary = try #require(session.candidates.first)
            #expect(primary.text == "你好")
            session.select(primary.index)
            #expect(session.preedit.isEmpty)
        }
        #expect(received == Array(repeating: "你好", count: 3))
        #expect(!FileManager.default.fileExists(atPath: root.appending(path: "RimeUser").path))
        settings.set("local", forKey: "predictionMode")
        session.context = { Issue.record("Cancelled prediction read host text"); return "" }
        session.switchSchema("fuyao_rime")
        for key in "nihao".utf8 { session.key(Int32(key)) }
        session.reset()
        try await Task.sleep(for: .milliseconds(150))
        #expect(session.candidates.isEmpty && session.preedit.isEmpty)
        #expect(received.count == 3)
    }
}
