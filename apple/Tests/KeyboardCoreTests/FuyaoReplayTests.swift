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
        if let model = ProcessInfo.processInfo.environment["FUYAO_TEST_RIME_MODEL"] {
            try await store.installPair(URL(filePath: path), URL(filePath: model))
            #expect(store.active?.edition == .keyboard)
        } else {
            try await store.install(URL(filePath: path))
        }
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
        let patch = (try? store.yaml("fuyao_rime.custom.yaml")) ?? ""
        if first.edition == .keyboard || patch.contains("lua_filter@*fuyao_smart") {
            session.switchSchema("fuyao_rime")
            for (code, conversion) in [("liangbaikuai", "200块钱"), ("yidianwubeisu", "1.5倍速")] {
                for key in code.utf8 { session.key(Int32(key)) }
                #expect(session.candidates.filter { $0.text == conversion }.count == 1)
                #expect(session.candidates.first?.isConversion == false)
                let item = try #require(session.candidates.first { $0.text == conversion && $0.isConversion })
                #expect(session.candidates.dropFirst().first == item)
                session.select(item.index)
                #expect(session.preedit.isEmpty && received.last == conversion)
                for key in code.utf8 { session.key(Int32(key)) }
                #expect(session.beginConversion(selection: nil) { true })
                #expect(session.candidates.contains { $0.text == conversion })
                session.endConversion()
                session.reset()
            }
            #expect(received.suffix(2) == ["200块钱", "1.5倍速"])
            let amounts = [
                ("double_pinyin", "ldblky"), ("double_pinyin_abc", "ltblkc"),
                ("double_pinyin_flypy", "llbdkk"), ("double_pinyin_jiajia", "lhbskx"),
                ("double_pinyin_mspy", "ldblky"), ("double_pinyin_sogou", "ldblky"),
                ("double_pinyin_ziguang", "lgbpky"), ("t9", "542642245824")
            ]
            for (schema, code) in amounts {
                session.switchSchema(schema)
                #expect(session.schemaID == schema)
                for key in code.utf8 { session.key(Int32(key)) }
                #expect(session.candidates.first?.text == "两百块")
                #expect(session.candidates.dropFirst().first?.text == "200块钱")
                session.reset()
            }
            for key in "9434269823478".utf8 { session.key(Int32(key)) }
            let speed = try #require(session.candidates.dropFirst().first)
            #expect(speed.text == "1.5倍速" && speed.isConversion)
            session.select(speed.index)
            #expect(received.last == "1.5倍速" && session.preedit.isEmpty)
            session.switchSchema("double_pinyin_flypy")
            #expect(session.beginConversion(selection: nil) { true })
            session.editConversion("mamama")
            #expect(session.candidates.contains { $0.text == "骉" || $0.text == "驫" })
            session.endConversion()
            #expect(session.schemaID == "double_pinyin_flypy")
        }
        let beforeCancel = received
        settings.set("local", forKey: "predictionMode")
        session.context = { Issue.record("Cancelled prediction read host text"); return "" }
        session.switchSchema("fuyao_rime")
        for key in "nihao".utf8 { session.key(Int32(key)) }
        session.reset()
        try await Task.sleep(for: .milliseconds(150))
        #expect(session.candidates.isEmpty && session.preedit.isEmpty)
        #expect(received == beforeCancel)
    }
}
