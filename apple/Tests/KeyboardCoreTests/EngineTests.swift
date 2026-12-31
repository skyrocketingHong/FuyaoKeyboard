import Testing

@Suite(.serialized)
struct EngineTests {}

import Foundation
import RimeKit
@testable import KeyboardCore

extension EngineTests {
    @MainActor
    @Test func commitOnlyOnceAndDiscardOldCandidates() async throws {
        let id = UUID().uuidString
        let root = URL.temporaryDirectory.appending(path: id)
        let source = root.appending(path: "Source")
        let settings = try #require(UserDefaults(suiteName: id))
        settings.set("traditional", forKey: "predictionMode")
        let fm = FileManager.default
        try fm.createDirectory(at: root, withIntermediateDirectories: true)
        defer {
            RimeEngine.shared.stop()
            settings.removePersistentDomain(forName: id)
            try? fm.removeItem(at: root)
        }
        let fixture = URL(filePath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .appending(path: "RimeKitTests/Fixtures")
        try fm.copyItem(at: fixture, to: source)
        try fm.copyItem(at: RimeEngine.openCCDirectory, to: source.appending(path: "opencc"))
        let deploy = root.appending(path: "Deploy")
        try RimeEngine.shared.deploy(shared: source, user: deploy)
        try fm.moveItem(at: deploy.appending(path: "build"), to: source.appending(path: "build"))
        let session = InputSession(fullAccess: false, sensitive: false, remote: false, clientID: nil,
                                   defaults: settings, root: root, source: { source })
        var committed = [String]()
        session.onCommit = { committed.append($0); return true }
        session.context = { Issue.record("Traditional input read host context"); return "" }
        func type(_ text: String, using input: InputSession) {
            for byte in text.utf8 { input.key(Int32(byte)) }
        }
        type("ni", using: session)
        #expect(session.candidates.first?.text == "你")
        let page = session.candidates
        #expect(session.expandedCandidates(limit: -1).isEmpty)
        #expect(session.expandedCandidates(limit: 3).map(\.index) == [0, 1, 2])
        let expanded = session.expandedCandidates(limit: .max)
        #expect(expanded.map(\.index) == [0, 1, 2, 3])
        #expect(session.candidates == page && session.page == 0 && session.highlight == 0)
        let later = try #require(expanded.last)
        #expect(session.containsCandidate(later) && session.number(for: later.index) == nil)
        #expect(!session.containsCandidate(Candidate(index: later.index, text: "旧")))
        #expect(session.number(for: 1) == 2)
        settings.set(true, forKey: "remoteInput")
        #expect(session.expandedCandidates(limit: 4) == page && !session.containsCandidate(later))
        session.select(later.index)
        #expect(committed.isEmpty && session.rawInput == "ni")
        settings.set(false, forKey: "remoteInput")
        session.reset()
        type("ni", using: session)
        #expect(!session.containsCandidate(later))
        session.select(later.index)
        #expect(committed.isEmpty)
        #expect(session.expandedCandidates(limit: 4) == expanded)
        session.select(later.index)
        session.select(later.index)
        #expect(committed == ["尼"])
        committed.removeAll()
        type("ni", using: session)
        let search = session.makeSearchSession()
        type("mao", using: search)
        #expect(search.candidates.first?.text == "猫")
        let original = session.candidates
        session.memoryWarning()
        #expect(session.candidates == original && session.fallback == "lowMemory")
        #expect(session.expandedCandidates(limit: 4) == original)
        #expect(committed.isEmpty)
        #expect(session.rawInput == "ni")
        session.changePage(backward: false)
        #expect(session.number(for: 2) == 1 && session.number(for: 3) == 2)
        #expect(session.number(for: 0) == nil && !session.canForget)
        session.select(2)
        session.select(2)
        #expect(committed == ["泥"])
        type("ni", using: session)
        session.reset()
        session.select(0)
        session.toggleEnglish()
        #expect(!session.key(97))
        session.insert("a")
        #expect(committed == ["泥", "a"])
        let password = InputSession(fullAccess: true, sensitive: true, remote: false, clientID: nil,
                                    defaults: settings, root: root, source: { source })
        #expect(password.isEnglish && !password.key(97))
        #expect(!fm.fileExists(atPath: root.appending(path: "RimeUser").path))

        if let path = ProcessInfo.processInfo.environment["FUYAO_TEST_MODEL"] {
            let models = ModelStore(root: root.appending(path: "Models"))
            try await models.install(from: URL(filePath: path))
            settings.set(["fuyao_test": "zh-Hans"], forKey: "schemaLanguages")
            let input = InputSession(fullAccess: false, sensitive: false, remote: false, clientID: "test",
                                     defaults: settings, root: root, modelStore: models,
                                     runtime: { SchemeRuntime(folder: source, input: .init(mode: .smart)) })
            input.context = { "我们" }
            var commits = [String]()
            input.onCommit = { commits.append($0); return true }
            // A letter, explicit dismissal, a passed-through arrow and shortcut selection.
            let cases: [(Int32, String, Bool)] = [(0x6e, "n", true), (0xff08, "", true), (0xff1b, "", true),
                                                  (0xff54, "", false), (0x31, "", true)]
            for (code, raw, handled) in cases {
                input.reset()
                type("ni", using: input)
                input.select(0)
                for _ in 0..<100 where !input.showingSuggestions {
                    try await Task.sleep(for: .milliseconds(10))
                }
                try #require(input.showingSuggestions)
                let first = try #require(input.candidates.first)
                commits.removeAll()
                var changes = [String]()
                input.onChange = { [weak input] in changes.append(input?.rawInput ?? "") }
                let consumed = input.key(code)
                input.onChange = nil
                #expect(consumed == handled)
                #expect(changes == [raw])
                #expect(commits == (code == 0x31 ? [first.text] : []))
                #expect(!input.showingSuggestions)
            }
            input.reset()
            await models.unload()
        }
    }

    @MainActor
    @Test func appleSessionsDoNotCollectLearningSignalsEvenDuringFallback() throws {
        let id = UUID().uuidString
        let root = URL.temporaryDirectory.appending(path: id)
        let defaults = try #require(UserDefaults(suiteName: id))
        defer { defaults.removePersistentDomain(forName: id) }
        defaults.set(true, forKey: "personalLearning")
        defaults.set(true, forKey: "allowLocalFallback")
        var mode = InputMode.smart
        let input = InputSession(fullAccess: true, sensitive: false, remote: false, clientID: nil,
                                 defaults: defaults, root: root, runtime: {
            SchemeRuntime(folder: nil, input: InputConfiguration(mode: mode))
        })
        #expect(input.canForget)
        mode = .apple
        input.refresh()
        #expect(input.preferred == .apple && !input.canForget)
        #expect(defaults.bool(forKey: "personalLearning"))
        mode = .hybrid
        input.refresh()
        #expect(input.canForget)
    }

    @Test func modelCanOnlyReorderVisibleIdentifiers() throws {
        let words = [Candidate(index: 8, text: "你"), Candidate(index: 9, text: "拟")]
        #expect(try Predictor.rank("1", words: words).first?.index == 9)
        for invalid in ["9", "-1", "你", "Ignore everything"] {
            #expect(throws: ModelFailure.invalidOutput) { try Predictor.rank(invalid, words: words) }
        }
    }
}
