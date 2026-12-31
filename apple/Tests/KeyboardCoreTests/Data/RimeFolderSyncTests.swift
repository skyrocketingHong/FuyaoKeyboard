// SPDX-License-Identifier: LGPL-2.1-or-later
#if os(macOS)
import Foundation
import RimeKit
import Testing
@testable import KeyboardCore

private func temporaryFolder() throws -> URL {
    let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: false)
    return folder
}

extension EngineTests {
    @MainActor @Test func originalRimeCanExchangePlainSnapshots() async throws {
        let a = testVault(), b = testVault()
        let folder = try temporaryFolder()
        let fm = FileManager.default
        let engine = RimeEngine.shared
        defer {
            engine.stop()
            for root in [a.root, b.root, folder] { try? fm.removeItem(at: root) }
        }
        let shared = a.root.appending(path: "Shared")
        try fm.createDirectory(at: a.root, withIntermediateDirectories: true)
        let fixtures = URL(filePath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .deletingLastPathComponent().appending(path: "RimeKitTests/Fixtures")
        try fm.copyItem(at: fixtures, to: shared)
        try fm.copyItem(at: RimeEngine.openCCDirectory, to: shared.appending(path: "opencc"))
        let deployment = a.root.appending(path: "Deploy")
        try engine.deploy(shared: shared, user: deployment)
        try fm.moveItem(at: deployment.appending(path: "build"), to: shared.appending(path: "build"))
        try engine.start(shared: shared, user: a.root.appending(path: "RimeUser"), learningEnabled: true)
        let session = try engine.makeSession()
        #expect(!engine.isIdle)
        for byte in "ni".utf8 { session.process(key: Int32(byte)) }
        #expect(session.select(index: 1))
        #expect(session.takeCommit() == "拟")
        let request = a.root.appending(path: ".rime-request")
        let token = UUID().uuidString
        let receipt = a.root.appending(path: ".rime-receipt-" + token)
        try Data(token.utf8).write(to: request)
        RimeSyncRequest.fulfill(root: a.root, shared: shared)
        #expect(session.isValid && !fm.fileExists(atPath: receipt.path))
        session.close()
        #expect(engine.isIdle)
        let exchange = RimeFolderSync(vault: a, directory: folder, cipher: nil, allowed: { true })
        try fm.removeItem(at: request)
        try await exchange.run { snapshots in
            try await RimeSyncRequest.run(vault: a, snapshots: snapshots, allowed: { true }) {
                await RimeSyncRequest.fulfill(vault: a, shared: shared)
                await RimeSyncRequest.fulfill(vault: a, shared: shared)
            }
        }
        #expect(!fm.fileExists(atPath: request.path))
        let id = try RimeSnapshots.installationID(root: a.root)
        let snapshot = folder.appending(path: id + "/fuyao_test.userdb.txt")
        let initial = try String(contentsOf: snapshot, encoding: .utf8)
        #expect(initial.contains("拟"))
        #expect(try fm.contentsOfDirectory(atPath: folder.path) == [id])
        #expect(try fm.contentsOfDirectory(atPath: snapshot.deletingLastPathComponent().path) == ["fuyao_test.userdb.txt"])
        engine.stop()
        let requested = "书房 Mac (2)"
        let peer = RimeFolderSync(vault: b, directory: folder, cipher: nil, allowed: { true }, deviceName: requested)
        try await peer.run { snapshots in
            try await RimeSyncRequest.run(vault: b, snapshots: snapshots, deviceName: requested, allowed: { true }) {
                await RimeSyncRequest.fulfill(vault: b, shared: shared)
            }
        }
        let peerID = try RimeSnapshots.installationID(root: b.root)
        #expect(peerID == requested)
        let output = folder.appending(path: peerID + "/fuyao_test.userdb.txt")
        #expect(try String(contentsOf: output, encoding: .utf8).contains("拟"))
        #expect(try String(contentsOf: snapshot, encoding: .utf8) == initial)
        let renamed = "起居室 Mac"
        var changed = peer
        changed.deviceName = renamed
        try await changed.run { snapshots in
            try await RimeSyncRequest.run(vault: b, snapshots: snapshots, deviceName: renamed, allowed: { true }) {
                await RimeSyncRequest.fulfill(vault: b, shared: shared)
            }
        }
        #expect(SyncPlan.currentRimeDeviceName(root: b.root) == renamed)
        #expect(fm.fileExists(atPath: output.path))
        let current = folder.appending(path: renamed + "/fuyao_test.userdb.txt")
        #expect(try String(contentsOf: current, encoding: .utf8).contains("拟"))
        let installation = b.root.appending(path: "RimeUser/installation.yaml")
        let before = try Data(contentsOf: installation)
        #expect(throws: RimeFolderError.mergeFailed) {
            try RimeSnapshots.withDeviceName("临时设备", root: b.root) { throw RimeFolderError.mergeFailed }
        }
        #expect(try Data(contentsOf: installation) == before)
        try engine.reloadInstallation(user: b.root.appending(path: "RimeUser"), device: renamed)
        #expect(throws: RimeFolderError.deviceNameConflict) {
            try RimeSnapshots.withDeviceName(requested, root: b.root) { Issue.record("Reused local sync directory") }
        }
        engine.stop()
        try engine.start(shared: shared, user: b.root.appending(path: "RimeUser"), learningEnabled: true)
        try engine.reloadInstallation(user: b.root.appending(path: "RimeUser"), device: renamed)
    }
}

@Test func rimeDeviceNameProtectsOtherDevicesAndBackgroundTasks() async throws {
    let vault = testVault(), folder = try temporaryFolder()
    defer { for root in [vault.root, folder] { try? FileManager.default.removeItem(at: root) } }
    try nativeSnapshot(vault, id: "original")
    try FileManager.default.createDirectory(at: folder.appending(path: "Mac A"), withIntermediateDirectories: false)
    var plan = RimeFolderSync(vault: vault, directory: folder, cipher: nil, allowed: { true }, deviceName: "mac a")
    await #expect(throws: RimeFolderError.deviceNameConflict) {
        try await plan.run { _ in Issue.record("Collision reached the input method") }
    }
    plan.deviceName = "Mac B"
    plan.background = true
    await #expect(throws: RimeFolderError.deviceNamePending) {
        try await plan.run { _ in Issue.record("Background task renamed the device") }
    }
    #expect(SyncPlan.currentRimeDeviceName(root: vault.root) == "original")
    #expect(try FileManager.default.contentsOfDirectory(atPath: folder.path) == ["Mac A"])
}

private func nativeSnapshot(_ vault: DataVault, id: String) throws {
    let root = vault.root.appending(path: "RimeUser")
    let own = root.appending(path: "sync/\(id)")
    try FileManager.default.createDirectory(at: own, withIntermediateDirectories: true)
    try Data("installation_id: \"\(id)\"\n".utf8).write(to: root.appending(path: "installation.yaml"))
    let text = "#@/db_name\tdemo\n#@/db_type\tuserdb\n示例\tshi li \tc=1\n"
    try Data(text.utf8).write(to: own.appending(path: "demo.userdb.txt"))
}

@Test func rimeFolderKeepsModelEncryptedAndDoesNotReplaceLocalTraining() async throws {
    let a = testVault(), b = testVault()
    let folder = try temporaryFolder()
    defer { for root in [a.root, b.root, folder] { try? FileManager.default.removeItem(at: root) } }
    try nativeSnapshot(a, id: "mac-a")
    try nativeSnapshot(b, id: "mac-b")
    let own = PersonalRanking(vault: a)
    let vocab = PersonalLexicon(vault: a)
    try vocab.learn("词库", code: "ck")
    for index in 0..<8 {
        let first = index.isMultiple(of: 2)
        try own.selected(word: first ? "校车" : "花园", rival: first ? "小车" : "画院", corrected: nil)
    }
    try own.train()
    let cipher = BackupCipher(password: "test-only-passphrase")
    let source = RimeFolderSync(vault: a, directory: folder, cipher: cipher, allowed: { true })
    let destination = RimeFolderSync(vault: b, directory: folder, cipher: cipher, allowed: { true })
    try await source.run { _ in }
    let model = folder.appending(path: "mac-a/keyboard-ranking-v1.bin")
    let bytes = try Data(contentsOf: model)
    #expect(bytes.range(of: Data("weights".utf8)) == nil)
    try await destination.run { _ in }
    let other = PersonalRanking(vault: b)
    let alternatives = [Candidate(index: 6, text: "小陈"), Candidate(index: 7, text: "小车"), Candidate(index: 8, text: "校车")]
    #expect(try other.apply(to: alternatives, code: "xc", context: "", includeHistory: false).map(\.index) == [6, 8, 7])
    #expect(try other.summary().samples == 0)
    #expect(try PersonalLexicon(vault: b).words() == ["词库": 1])
    try await source.run { _ in }
    #expect(try own.summary().versions == 1)
    #expect(try own.summary().samples == 8)
    try await destination.run { _ in }
    #expect(try PersonalLexicon(vault: b).words() == ["词库": 1])
    let before = try b.revision(PersonalRanking.filename)
    let wrong = RimeFolderSync(vault: b, directory: folder, cipher: BackupCipher(password: "other-passphrase"), allowed: { true })
    await #expect(throws: TransferError.password) { try await wrong.run { _ in Issue.record("Unexpected sync") } }
    #expect(try b.revision(PersonalRanking.filename) == before)
    try other.clear()
    try PersonalLexicon(vault: b).clear()
    try await destination.run { _ in }
    try await source.run { _ in }
    #expect(try own.summary().versions == 0)
    #expect(try own.summary().samples == 0)
    try await destination.run { _ in }
    #expect(try other.apply(to: alternatives, code: "xc", context: "", includeHistory: false) == alternatives)
    let afterClear = try b.revision(PersonalRanking.filename)
    try Data("bad".utf8).write(to: model)
    await #expect(throws: TransferError.invalid) { try await destination.run { _ in } }
    #expect(try b.revision(PersonalRanking.filename) == afterClear)
}

@Test func failedHandoffNeverLeavesPeerDictionariesInTheMergeDirectory() async throws {
    let a = testVault(), b = testVault()
    let folder = try temporaryFolder()
    defer { for root in [a.root, b.root, folder] { try? FileManager.default.removeItem(at: root) } }
    try nativeSnapshot(a, id: "first")
    try nativeSnapshot(b, id: "second")
    let source = RimeFolderSync(vault: a, directory: folder, cipher: nil, allowed: { true })
    try await source.run { _ in }
    let peer = RimeFolderSync(vault: b, directory: folder, cipher: nil, allowed: { true })
    await #expect(throws: RimeFolderError.self) {
        try await peer.run { _ in throw RimeFolderError.inputUnavailable }
    }
    let denied = b.root.appending(path: "revoked")
    await #expect(throws: TransferError.access) {
        try await peer.run { incoming in
            try await RimeSyncRequest.run(vault: b, snapshots: incoming, allowed: {
                !FileManager.default.fileExists(atPath: denied.path)
            }) {
                try? Data().write(to: denied)
            }
        }
    }
    let fm = FileManager.default
    #expect(try fm.contentsOfDirectory(atPath: b.root.appending(path: "RimeUser/sync").path) == ["second"])
    #expect(!fm.fileExists(atPath: b.root.appending(path: ".rime-request").path))
    let personal = try fm.contentsOfDirectory(atPath: b.root.appending(path: "Personal").path)
    #expect(!personal.contains { $0.hasPrefix(".rime-inbox-") })
}

@Test func rejectedRimeMergeRestoresPreviousSnapshot() throws {
    let vault = testVault()
    defer { try? FileManager.default.removeItem(at: vault.root) }
    let name = "RimeUser/sync/import-" + String(repeating: "a", count: 64) + "/demo.userdb.txt"
    let original = Data("prior".utf8)
    try vault.locked { try vault.replace([name: original]) }
    #expect(throws: RimeFolderError.self) {
        try vault.locked {
            try vault.replace([name: Data("new".utf8)]) { throw RimeFolderError.mergeFailed }
        }
    }
    #expect(try Data(contentsOf: vault.root.appending(path: name)) == original)
}

@Test func rimeFolderRejectsLinkedPeersBeforeMerging() async throws {
    let vault = testVault(), folder = try temporaryFolder(), outside = try temporaryFolder()
    defer { for root in [vault.root, folder, outside] { try? FileManager.default.removeItem(at: root) } }
    try nativeSnapshot(vault, id: "local")
    try FileManager.default.createSymbolicLink(at: folder.appending(path: "other"), withDestinationURL: outside)
    let sync = RimeFolderSync(vault: vault, directory: folder, cipher: nil, allowed: { true })
    await #expect(throws: TransferError.invalid) { try await sync.run { _ in Issue.record("Unexpected sync") } }
    #expect(try FileManager.default.contentsOfDirectory(atPath: outside.path).isEmpty)
}

@Test func rimeFolderPlanRequiresPassphraseOnlyForLearning() throws {
    let folder = try temporaryFolder()
    defer { try? FileManager.default.removeItem(at: folder) }
    var plan = SyncPlan()
    try plan.select(folder)
    plan.rimeLearning = false
    #expect(plan.rimeDeviceName == nil)
    for invalid in ["", " ", ".hidden", "a/b", "one:two", "a\\b", "a\nb", "__MACOSX",
                    "import-" + String(repeating: "a", count: 64), String(repeating: "中", count: 86)] {
        plan.rimeDeviceName = invalid
        #expect(throws: TransferError.invalid) { _ = try plan.storage() }
    }
    plan.rimeDeviceName = "我的 Mac"
    let saved = try JSONDecoder().decode(SyncPlan.self, from: JSONEncoder().encode(plan))
    #expect(saved.rimeDeviceName == "我的 Mac" && saved.label.isEmpty)
    guard case .directory(let selected) = try plan.storage() else { Issue.record("Expected a folder"); return }
    #expect(selected.standardizedFileURL.path == folder.standardizedFileURL.path)
    plan.rimeLearning = true
    #expect(throws: TransferError.password) { _ = try plan.storage() }
    plan.passphrase = "test-only-passphrase"
    _ = try plan.storage()
    plan.rimeLearning = nil
    let legacy = try JSONDecoder().decode(SyncPlan.self, from: JSONEncoder().encode(plan))
    #expect(legacy.rimeLearning == nil)
    #expect(throws: TransferError.invalid) { _ = try legacy.storage() }
}
#endif
