// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import Testing
@testable import KeyboardCore

@Test func directorySharesAndForgetsAcrossDevices() async throws {
    let a = testVault(), b = testVault()
    let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: false)
    defer {
        for root in [a.root, b.root, folder] { try? FileManager.default.removeItem(at: root) }
    }
    func exchange(_ vault: DataVault, _ allowed: Bool = true) -> LearningExchange {
        LearningExchange(vault: vault, storage: .directory(folder),
            cipher: BackupCipher(password: "synthetic-data"), source: vault.root.lastPathComponent
                .replacingOccurrences(of: "-", with: "").lowercased(),
            label: "Testing", dictionaries: false, allowed: { allowed })
    }
    let one = PersonalLexicon(vault: a), two = PersonalLexicon(vault: b)
    let empty = SyncIndex(heads: [])
    try one.learn("词库", code: "ck")
    let first = try await exchange(a).run(previous: empty)
    let second = try await exchange(b).run(previous: empty)
    #expect(try two.matches(code: "ck", context: "") == ["词库"])
    let duplicate = try await exchange(a).run(previous: first)
    #expect(try one.words() == ["词库": 1])
    #expect(duplicate.heads.count == 2)
    #expect(duplicate.heads.last == first.heads.last)
    try two.forget("词库")
    _ = try await exchange(b).run(previous: second)
    let latest = try await exchange(a).run(previous: duplicate)
    #expect(try one.words().isEmpty)
    #expect(throws: TransferError.conflict) { try first.validate(previous: latest) }
    await #expect(throws: TransferError.access) { _ = try await exchange(a, false).run(previous: latest) }
}

@Test func davRequiresHTTPSAndStrongETags() {
    for url in ["http://example.org", "https://name@example.org", "https://example.org/a/../data",
                "https://example.org/a%2fb", "https://example.org/?x=1", "https://example.org/#here"] {
        #expect(throws: TransferError.invalid) {
            _ = try SyncDAV(directory: url, username: "test", password: "synthetic", wifiOnly: true)
        }
    }
    #expect(!SyncDAV.isStrong("W/\"weak\""))
    #expect(!SyncDAV.isStrong("\"a\", \"b\""))
    #expect(SyncDAV.isStrong("\"valid\""))
}

@Test func recoverInterruptedImportAndRejectTraversal() throws {
    let vault = testVault()
    defer { try? FileManager.default.removeItem(at: vault.root) }
    let clips = ClipStore(vault: vault)
    try clips.add("before")
    let original = try Data(contentsOf: vault.root.appending(path: "Personal/history"))
    try clips.add("after")
    struct Interrupted: Codable {
        let paths: [String]
        let originals: [String: Data]
    }
    try vault.save(Interrupted(paths: ["Personal/history"], originals: ["Personal/history": original]), name: ".pending")
    #expect(throws: TransferError.conflict) { _ = try ClipStore(vault: vault, writable: false).entries() }
    #expect(try clips.entries().map(\.text) == ["before"])
    #expect(throws: TransferError.invalid) { try vault.replace(["Personal/../outside": original]) }
}

@Test func permissionRevocationBeforeAnnouncementLeavesLocalDataIntact() async throws {
    let a = testVault(), b = testVault()
    let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: false)
    defer {
        for root in [a.root, b.root, folder] { try? FileManager.default.removeItem(at: root) }
    }
    try PersonalLexicon(vault: a).learn("其他词条")
    try PersonalLexicon(vault: b).learn("本机词条")
    let cipher = BackupCipher(password: "synthetic-data")
    let remote = LearningExchange(vault: a, storage: .directory(folder), cipher: cipher,
        source: String(repeating: "a", count: 32), label: "A", dictionaries: false, allowed: { true })
    let empty = SyncIndex(heads: [])
    _ = try await remote.run(previous: empty)
    let before = try b.revision(LexiconState.name)
    let revoked = LearningExchange(vault: b, storage: .directory(folder), cipher: cipher,
        source: String(repeating: "b", count: 32), label: "B", dictionaries: false) {
        let names = try? FileManager.default.contentsOfDirectory(atPath: folder.path)
        return names?.filter { $0.hasSuffix(".bin") }.count == 1
    }
    await #expect(throws: TransferError.access) { _ = try await revoked.run(previous: empty) }
    #expect(try b.revision(LexiconState.name) == before)
    #expect(try PersonalLexicon(vault: b).words() == ["本机词条": 1])
    let names = try FileManager.default.contentsOfDirectory(atPath: folder.path)
    #expect(names.filter { $0.hasSuffix(".head") }.count == 1)
}
