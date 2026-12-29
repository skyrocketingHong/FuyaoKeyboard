// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import RimeKit
import Testing
@testable import KeyboardCore

extension EngineTests {
    @MainActor
    @Test func conversionsRespectNativeBoundariesAndCommitOnce() throws {
        let id = UUID().uuidString
        let root = URL.temporaryDirectory.appending(path: id)
        let source = root.appending(path: "Source")
        let settings = try #require(UserDefaults(suiteName: id))
        settings.set("traditional", forKey: "predictionMode")
        let files = FileManager.default
        try files.createDirectory(at: root, withIntermediateDirectories: true)
        defer {
            RimeEngine.shared.stop()
            settings.removePersistentDomain(forName: id)
            try? files.removeItem(at: root)
        }
        let fixture = URL(filePath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .appending(path: "RimeKitTests/Fixtures")
        try files.copyItem(at: fixture, to: source)
        try files.copyItem(at: RimeEngine.openCCDirectory, to: source.appending(path: "opencc"))
        let dictionary = source.appending(path: "fuyao_test.dict.yaml")
        var text = try String(contentsOf: dictionary, encoding: .utf8)
        text += "\n两百块\tq\t200\n量表快\tq\t150\n一点五倍速\tx\t100\n两百\ta\t130\n亮白\ta\t110\n"
        try text.write(to: dictionary, atomically: true, encoding: .utf8)
        let deploy = root.appending(path: "Deploy")
        try RimeEngine.shared.deploy(shared: source, user: deploy)
        try files.moveItem(at: deploy.appending(path: "build"), to: source.appending(path: "build"))
        let session = InputSession(fullAccess: false, sensitive: false, remote: false, clientID: nil,
                                   defaults: settings, root: root, source: { source })
        var committed = [String]()
        session.onCommit = { committed.append($0); return true }
        session.context = { Issue.record("Conversions must not inspect the editor"); return "" }
        session.key(113)
        #expect(session.schemaID == "fuyao_test")
        #expect(session.candidates.first?.text == "两百块")
        #expect(session.candidates.dropFirst().first?.text == "200块钱")
        #expect(session.candidates.contains { $0.text == "贰佰元整" })
        let word = try #require(session.candidates.first { $0.text == "200块钱" })
        #expect(word.isConversion && session.number(for: word.index) == nil)
        #expect(session.number(for: 1) == 2)
        #expect(session.makeSearchSession().canConvert == false)
        #expect(committed.isEmpty)
        session.moveCaret(to: 0)
        #expect(!session.candidates.contains { $0.isConversion })
        session.moveCaret(to: 1)
        session.select(word.index)
        #expect(committed.isEmpty)
        session.key(50)
        #expect(committed == ["量表快"])
        session.key(120)
        let speed = try #require(session.candidates.first { $0.text == "1.5倍速" })
        session.select(speed.index)
        session.select(speed.index)
        #expect(committed == ["量表快", "1.5倍速"])
        #expect(session.rawInput.isEmpty)
        session.key(113)
        session.key(122)
        #expect(!session.candidates.contains { $0.isConversion })
        #expect(!session.canConvert)
        session.reset()
        session.key(113)
        #expect(session.beginConversion(selection: nil) { true })
        #expect(session.conversionText == "两百块")
        session.endConversion()
        #expect(session.rawInput == "q")
        session.reset()
        var current = true
        #expect(session.beginConversion(selection: "繁體") { current })
        let simplified = try #require(session.candidates.first { $0.text == "繁体" })
        current = false
        session.select(simplified.index)
        #expect(committed.count == 2)
        #expect(session.beginConversion(selection: nil) { true })
        session.editConversion("200")
        let amount = try #require(session.candidates.first { $0.text == "贰佰元整" })
        session.select(amount.index)
        #expect(committed == ["量表快", "1.5倍速", "贰佰元整"])
        for mode in [PredictionMode.local, .apple, .traditional] {
            settings.set(mode.rawValue, forKey: "predictionMode")
            session.key(120)
            #expect(session.candidates.contains { $0.text == "1.5倍速" })
            session.reset()
        }
        session.key(97)
        #expect(session.candidates.prefix(2).map(\.text) == ["两百", "亮白"])
        #expect(session.candidates.dropFirst(2).first?.text == "200")
        session.reset()
        settings.set(true, forKey: "disableSmartConversion")
        session.key(113)
        #expect(!session.candidates.contains { $0.isConversion })
        settings.set(true, forKey: "remoteInput")
        #expect(!session.beginConversion(selection: "200") { true })
        #expect(!files.fileExists(atPath: root.appending(path: "RimeUser").path))
    }
}
