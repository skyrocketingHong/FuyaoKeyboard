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
        if let model = ProcessInfo.processInfo.environment["FUYAO_TEST_RIME_MODEL"],
           ProcessInfo.processInfo.environment["FUYAO_TEST_OPTIONAL_RIME"] == nil {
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
            session.switchSchema("fuyao_rime")
            for byte in "mamama".utf8 { session.key(Int32(byte)) }
            let page = session.candidates
            let component = try #require(session.componentCandidates().first { $0.text == "骉" || $0.text == "驫" })
            #expect(session.candidates == page && session.rawInput == "mamama" && session.containsCandidate(component))
            #expect(session.componentCandidates().contains(component) && session.number(for: component.index) == nil)
            let count = received.count
            settings.set(true, forKey: "remoteInput")
            #expect(session.componentCandidates().isEmpty && !session.containsCandidate(component))
            session.select(component.index)
            settings.set(false, forKey: "remoteInput")
            session.select(component.index, explicit: false)
            #expect(received.count == count)
            session.select(component.index)
            session.select(component.index)
            #expect(received.count == count + 1 && received.last == component.text && session.rawInput.isEmpty)
        }
        if ProcessInfo.processInfo.environment["FUYAO_TEST_V6_PATHS"] == "1",
           let model = ProcessInfo.processInfo.environment["FUYAO_TEST_MODEL"] {
            let models = ModelStore(root: root.appending(path: "Models"))
            try await models.install(from: URL(filePath: model))
            let session = InputSession(fullAccess: false, sensitive: false, remote: false, clientID: nil,
                                       defaults: settings, root: root, modelStore: models,
                                       runtime: { SchemeRuntime(folder: store.activeURL, input: .init(mode: .smart)) })
            var commits = [String]()
            session.onCommit = { commits.append($0); return true }
            session.switchSchema("fuyao_rime")
            for (code, target) in [("jwyqcf", "今晚一起吃饭"), ("fyjp", "扶摇键盘"), ("xa", "西安")] {
                for key in code.utf8 { session.key(Int32(key)) }
                let initial = session.candidates
                try await Task.sleep(for: .milliseconds(900))
                #expect(session.actualMode == .local)
                #expect(session.candidates.first == initial.first)
                #expect(session.number(for: 0) == 1)
                #expect(Set(initial.map(\.index)).isSubset(of: Set(session.candidates.map(\.index))))
                let chosen = try #require(session.candidates.first { $0.text == target }, "missing candidate for \(code)")
                if chosen.isModelPath { #expect(session.number(for: chosen.index) == nil) }
                session.select(chosen.index)
                session.select(chosen.index)
                #expect(commits.last == target && session.preedit.isEmpty)
                session.reset()
            }
            #expect(commits == ["今晚一起吃饭", "扶摇键盘", "西安"])
            if await models.information?.format == 6 {
                for (id, code) in [("double_pinyin_flypy", "nihc"), ("t9", "64426")] {
                    session.switchSchema(id)
                    for byte in code.utf8 { session.key(Int32(byte)) }
                    let initial = session.candidates
                    try await Task.sleep(for: .milliseconds(900))
                    #expect(session.actualMode == .local && session.rawInput == code)
                    #expect(Set(initial.map(\.index)).isSubset(of: Set(session.candidates.map(\.index))))
                    let word = try #require(session.candidates.first { $0.text == "你好" })
                    session.select(word.index)
                    #expect(commits.last == "你好" && session.preedit.isEmpty)
                    session.reset()
                }
            }
            await models.unload()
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

extension EngineTests {
    @MainActor
    @Test(.enabled(if: ProcessInfo.processInfo.environment["FUYAO_TEST_OPTIONAL_RIME"] != nil &&
                        ProcessInfo.processInfo.environment["FUYAO_TEST_RIME_MODEL"] != nil))
    func optionalGrammarReplay() async throws {
        let env = ProcessInfo.processInfo.environment
        let package = URL(filePath: try #require(env["FUYAO_TEST_OPTIONAL_RIME"]))
        let model = URL(filePath: try #require(env["FUYAO_TEST_RIME_MODEL"]))
        let root = URL.temporaryDirectory.appending(path: UUID().uuidString)
        let store = SchemeStore(root: root.appending(path: "store"))
        defer {
            RimeEngine.shared.stop()
            try? FileManager.default.removeItem(at: root)
        }
        let suite = UUID().uuidString
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        defaults.set("apple", forKey: "predictionMode")
        let session = InputSession(fullAccess: false, sensitive: false, remote: false, clientID: nil,
                                   defaults: defaults, root: root, runtime: { store.runtime })
        var commits = [String]()
        session.onCommit = { commits.append($0); return true }
        func check(installed: Bool, enabled: Bool, mode: InputMode) throws -> SchemeSnapshot {
            let active = try #require(store.active)
            let directory = try #require(store.activeURL)
            let receipt = try #require(active.wanxiang)
            #expect(receipt.installed == installed && receipt.enabled == enabled && receipt.bytes > 0)
            #expect(active.input?.mode == mode)
            session.refresh()
            #expect(session.preferred == mode.predictor)
            let count = commits.count
            for key in "nihao".utf8 { session.key(Int32(key)) }
            let first = try #require(session.candidates.first)
            session.select(first.index)
            #expect(commits.last == "你好" && commits.count == count + 1)
            session.reset()
            let grammar = try RimeEngine.shared.compiledGrammar(in: directory.appending(path: "build/fuyao_rime.schema.yaml"))
            #expect(grammar == (enabled ? "wanxiang-lts-zh-hans" : nil))
            #expect(FileManager.default.fileExists(atPath: directory.appending(path: KeyboardPackage.model).path) == installed)
            return active
        }
        try await store.install(package, input: InputConfiguration())
        _ = try check(installed: false, enabled: false, mode: .hybrid)
        try await store.install(model)
        let withModel = try check(installed: true, enabled: true, mode: .hybrid)
        try await store.configure(.init(mode: .smart), for: withModel.id)
        let disabled = try check(installed: true, enabled: false, mode: .smart)
        try await store.configure(.init(mode: .traditional, optionalWanxiang: false), for: disabled.id)
        let traditional = try check(installed: true, enabled: false, mode: .traditional)
        try await store.configure(.init(mode: .traditional), for: traditional.id)
        _ = try check(installed: true, enabled: true, mode: .traditional)
        try await store.rollback()
        _ = try check(installed: true, enabled: false, mode: .traditional)
    }
}
