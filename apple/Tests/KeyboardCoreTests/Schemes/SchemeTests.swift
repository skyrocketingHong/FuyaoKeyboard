import Foundation
import Testing
@testable import KeyboardCore

extension EngineTests {
    @Test func deployPatchUpdateAndRollback() async throws {
        let files = FileManager.default
        let root = files.temporaryDirectory.appending(path: UUID().uuidString)
        try files.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? files.removeItem(at: root) }
        let store = SchemeStore(root: root.appending(path: "store"))
        let file = root.appending(path: "test.zip")
        try BackupZIP.write([
            "default.yaml": Data("config_version: '1'\nschema_list: [{schema: test}]\n".utf8),
            "test.schema.yaml": Data("schema: {schema_id: test, name: Test, version: '1'}\n".utf8),
            "lua/remote.lua": Data("error()".utf8),
            "build/default.yaml": Data(),
            "rime.lua": Data(),
            "installation.yaml": Data(),
            "test.userdb/LOCK": Data(),
            "obsolete.txt": Data()
        ]).write(to: file)
        try await store.install(file, version: "20261210", base: nil)
        let first = try #require(store.active)
        #expect(first.schemas.map(\.id) == ["test"])
        let directory = try #require(store.activeURL)
        for name in ["lua/remote.lua", "test.userdb", "rime.lua", "installation.yaml", ".deploy"] {
            #expect(!files.fileExists(atPath: directory.appending(path: name).path))
        }
        #expect(files.fileExists(atPath: directory.appending(path: "lua/fuyao_radical.lua").path))
        await #expect(throws: (any Error).self) {
            try await store.save("default.custom.yaml", text: "patch: [", in: first.id)
        }
        #expect(store.active?.id == first.id)
        let patch = "patch:\n  menu/page_size: 6\n"
        try await store.save("default.custom.yaml", text: patch, in: first.id)
        let edited = try #require(store.active)
        #expect(first.id != edited.id)
        #expect(try store.yaml("default.custom.yaml") == patch)
        let readme = "适用版本: 20261210 -> 20261211\n已从配置包移除\n  - obsolete.txt\n"
        try BackupZIP.write([
            "INCREMENTAL-README.txt": Data(readme.utf8),
            "default.custom.yaml": Data("patch: {}".utf8)
        ]).write(to: file)
        try await store.install(file, version: "20261211", base: "20261210")
        #expect(store.active?.version == "20261211")
        #expect(try store.yaml("default.custom.yaml") == patch)
        let updated = try #require(store.activeURL)
        #expect(!files.fileExists(atPath: updated.appending(path: "obsolete.txt").path))
        if geteuid() != 0 {
            // A permission failure must not promote the rollback slot and
            // then prune a still-published scheme as an abandoned directory.
            let permissions = try #require(files.attributesOfItem(atPath: updated.path)[.posixPermissions])
            try files.setAttributes([.posixPermissions: 0], ofItemAtPath: updated.path)
            defer { try? files.setAttributes([.posixPermissions: permissions], ofItemAtPath: updated.path) }
            await #expect(throws: SchemeError.storageUnavailable) { try await store.install(file) }
        }
        #expect(store.activeURL == updated)
        try await store.rollback()
        #expect(store.active?.id == edited.id)
        await #expect(throws: SchemeError.incompatibleDelta) { try await store.install(file) }
        try BackupZIP.write(["../outside.yaml": Data()]).write(to: file)
        await #expect(throws: SchemeError.invalidArchive) { try await store.install(file) }
        #expect(store.active?.id == edited.id)
        try BackupZIP.write(["default.yaml": Data("missing: true".utf8)]).write(to: file)
        await #expect(throws: SchemeError.deploymentFailed) { try await store.install(file) }
        let cancelled = Task {
            withUnsafeCurrentTask { $0?.cancel() }
            try await store.install(file)
        }
        await #expect(throws: CancellationError.self) { try await cancelled.value }
        #expect(store.active?.id == edited.id)
        #expect(store.canRollback)
        #expect(try store.yaml("default.custom.yaml") == patch)
    }

    @Test func incrementalReadme() throws {
        let header = "适用版本：20261210-v2 -> 20261211\n新增文件\n  - added.yaml\n已从配置包移除\n"
        let data = header + "  - installation.yaml\n  - a.userdb/x.txt\n  - a.yaml\n"
        #expect(try SchemeArchive.deletions(data, from: "20261210-v2", to: "20261211") == ["a.yaml"])
        #expect(throws: SchemeError.incompatibleDelta) {
            try SchemeArchive.deletions(data, from: "20261210", to: "20261211")
        }
        #expect(throws: SchemeError.invalidArchive) {
            try SchemeArchive.deletions(header + "  - ../a.yaml", from: "20261210-v2", to: "20261211")
        }
    }
}

@Test func schemeImportDistinguishesSourceAndDestinationFailures() async throws {
    let files = FileManager.default
    let root = files.temporaryDirectory.appending(path: UUID().uuidString)
    defer { try? files.removeItem(at: root) }
    let folder = root.appending(path: "store")
    let store = SchemeStore(root: folder)
    let file = root.appending(path: "test.zip")
    await #expect(throws: SchemeError.unreadableArchive) { try await store.install(file) }
    try Data("truncated".utf8).write(to: file)
    await #expect(throws: SchemeError.invalidArchive) { try await store.install(file) }
    try BackupZIP.write(["nested/default.yaml": Data()]).write(to: file)
    await #expect(throws: SchemeError.missingDefault) { try await store.install(file) }
    #expect(try files.contentsOfDirectory(atPath: folder.path) == [".install.lock"])
    let blocked = SchemeStore(root: file.appending(path: "store"))
    await #expect(throws: SchemeError.storageUnavailable) { try await blocked.install(file) }
    #expect(store.active == nil)
}

@Test func schemeStorageReportsFullVolumeAndQuota() {
    #expect(SchemeError.storage(CocoaError(.fileWriteOutOfSpace)) == .insufficientSpace)
    #expect(SchemeError.storage(POSIXError(.ENOSPC)) == .insufficientSpace)
    let quota = CocoaError(.fileWriteUnknown, userInfo: [NSUnderlyingErrorKey: POSIXError(.EDQUOT)])
    #expect(SchemeError.storage(quota) == .insufficientSpace)
    #expect(SchemeError.storage(POSIXError(.EACCES)) == .storageUnavailable)
}

@Test func fuyaoReleaseOrdering() throws {
    let release = FuyaoRimeRelease(tag_name: "v20261219-v10", assets: [])
    #expect(try release.available(after: "20261219-v2") == "20261219-v10")
    #expect(try release.available(after: "20261219-v10") == nil)
    #expect(try release.available(after: "20261220") == nil)
    #expect(FuyaoRimeRelease.ordinal("20260229") == nil)
    #expect(FuyaoRimeRelease.ordinal("20261219-v0001") == nil)
    #expect(FuyaoRimeRelease.ordinal("../unexpected") == nil)
}

extension EngineTests {
    @Test func keyboardEditionRequiresVerifiedModelAndItsOwnDelta() async throws {
        let root = URL.temporaryDirectory.appending(path: UUID().uuidString)
        let files = FileManager.default
        try files.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? files.removeItem(at: root) }
        let store = SchemeStore(root: root.appending(path: "store"))
        let file = root.appending(path: "test.zip")
        let model = root.appending(path: "model.zip")
        let bytes = Data("synthetic".utf8)
        try bytes.write(to: root.appending(path: "digest"))
        let digest = try KeyboardPackage.digest(root.appending(path: "digest"))
        func manifest(_ version: String) -> Data {
            Data("""
            {"format":1,"variant":"keyboard","version":"\(version)","modelSha256":"\(digest)","modelVersion":"20261210"}
            """.utf8)
        }
        let common = [
            "default.yaml": Data("config_version: '1'\nschema_list: [{schema: test}]\n".utf8),
            "test.schema.yaml": Data("schema: {schema_id: test, name: Test, version: '1'}\n".utf8)
        ]
        var keyboard = common
        keyboard[KeyboardPackage.name] = manifest("20261210")
        try BackupZIP.write(keyboard).write(to: file)
        await #expect(throws: SchemeError.missingModel) { try await store.install(file) }
        #expect(store.active == nil)
        let label = Data("20261210\n".utf8)
        try BackupZIP.write([KeyboardPackage.model: Data("wrong".utf8), KeyboardPackage.label: label]).write(to: model)
        await #expect(throws: SchemeError.invalidArchive) { try await store.installPair(file, model) }
        try BackupZIP.write([KeyboardPackage.model: bytes, KeyboardPackage.label: label]).write(to: model)
        try await store.installPair(model, file)
        #expect(store.active?.edition == .keyboard)
        try await store.install(file, version: "20261210", base: nil, edition: .keyboard)
        let delta = [SchemeArchive.instruction: Data("适用版本: 20261210 -> 20261211\n".utf8),
                     KeyboardPackage.name: manifest("20261211")]
        try BackupZIP.write(delta).write(to: file)
        await #expect(throws: SchemeError.incompatibleDelta) {
            try await store.install(file, version: "20261211", base: "20261210", edition: .full)
        }
        try await store.install(file, version: "20261211", base: "20261210", edition: .keyboard)
        try BackupZIP.write(common).write(to: file)
        try await store.install(file, version: "20261211", base: nil, edition: .full)
        #expect(store.active?.edition == .full)
        #expect(SchemeEdition.preferred(for: store.active) == .full)
        #expect(SchemeEdition.preferred(for: nil) == .keyboard)
        let legacy = SchemeSnapshot(id: UUID(), version: "20261209", edition: nil, schemas: [], edits: [])
        #expect(SchemeEdition.preferred(for: legacy) == .full)
        try await store.rollback()
        #expect(store.active?.edition == .keyboard && store.active?.version == "20261211")
        let folder = try #require(store.activeURL)
        #expect(try Data(contentsOf: folder.appending(path: KeyboardPackage.model)) == bytes)
        #expect(try FuyaoRimeRelease(tag_name: "v20261211", assets: [])
            .available(after: "20261211", switching: true) == "20261211")
    }
}

@Test func inputProfilesPreserveAppleAndSeparatePredictionFromGrammar() throws {
    let name = UUID().uuidString
    let defaults = try #require(UserDefaults(suiteName: name))
    defer { defaults.removePersistentDomain(forName: name) }
    #expect(InputConfiguration.initial(defaults).mode == .hybrid)
    defaults.set("local", forKey: "predictionMode")
    #expect(InputConfiguration.initial(defaults).mode == .hybrid)
    defaults.set("apple", forKey: "predictionMode")
    #expect(InputConfiguration.initial(defaults).mode == .apple)
    defaults.set("traditional", forKey: "predictionMode")
    #expect(InputConfiguration.initial(defaults).mode == .traditional)
    for value in [false, true] {
        #expect(InputConfiguration(mode: .traditional, optionalWanxiang: value).usesWanxiang == value)
        #expect(InputConfiguration(mode: .smart, optionalWanxiang: value).usesWanxiang == false)
        #expect(InputConfiguration(mode: .hybrid, optionalWanxiang: value).usesWanxiang)
    }
    #expect(InputMode.traditional.predictor == .traditional)
    #expect(InputMode.smart.predictor == .local)
    #expect(InputMode.hybrid.predictor == .local)
    #expect(InputMode.apple.predictor == .apple)
}

extension EngineTests {
    @Test func optionalModelPreservesCustomEditsAndRejectsStaleOrInvalidWeights() async throws {
        let root = URL.temporaryDirectory.appending(path: UUID().uuidString)
        let files = FileManager.default
        try files.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? files.removeItem(at: root) }
        let store = SchemeStore(root: root.appending(path: "store"))
        let package = root.appending(path: "scheme.zip")
        let model = root.appending(path: "model.zip")
        let bytes = Data("synthetic".utf8)
        let digestURL = root.appending(path: "digest")
        try bytes.write(to: digestURL)
        let digest = try KeyboardPackage.digest(digestURL)
        let line = "  # \"grammar/language\": \"wanxiang-lts-zh-hans\""
        let patch = "patch:\n\(line)\n  \"menu/page_size\": 6\n"
        func writePackage(version: String, checksum: String, length: Int) throws {
            let metadata = Data("""
            {"format":1,"variant":"keyboard","version":"\(version)","modelSha256":"\(checksum)",
            "modelVersion":"20261210","modelOptional":true,"modelBytes":\(length)}
            """.utf8)
            try BackupZIP.write([
                "default.yaml": Data("config_version: '1'\nschema_list: [{schema: fuyao_rime}]\n".utf8),
                "fuyao_rime.schema.yaml": Data("schema: {schema_id: fuyao_rime, name: Test, version: '1'}\n".utf8),
                KeyboardPackage.patchName: Data(patch.utf8), KeyboardPackage.name: metadata
            ]).write(to: package)
        }
        try writePackage(version: "20261210", checksum: digest, length: bytes.count)
        try await store.install(package, input: .init(mode: .hybrid))
        let empty = try #require(store.active)
        #expect(empty.wanxiang?.enabled == false && empty.wanxiang?.installed == false && empty.version == nil)
        let user = patch + "  \"translator/comment_format\": []\n"
        try await store.save(KeyboardPackage.patchName, text: user, in: empty.id)
        let edited = try #require(store.active)
        try BackupZIP.write([KeyboardPackage.model: bytes, KeyboardPackage.label: Data("20261210\n".utf8)]).write(to: model)
        await #expect(throws: SchemeError.invalidEdit) {
            try await store.configure(.init(), for: empty.id, model: model)
        }
        try await store.install(model)
        let active = try #require(store.active)
        #expect(active.wanxiang?.enabled == true)
        #expect(try store.yaml(KeyboardPackage.patchName) == user.replacingOccurrences(of: "# ", with: ""))
        #expect(edited.id != active.id)
        try writePackage(version: "20261211", checksum: digest, length: bytes.count + 1)
        await #expect(throws: SchemeError.invalidArchive) { try await store.installPair(package, model) }
        #expect(store.active?.id == active.id)
        await #expect(throws: SchemeError.missingModel) {
            try await store.install(package, version: "20261211", base: nil, edition: .keyboard, input: .init())
        }
        #expect(store.active?.id == active.id)
        try await store.install(package, version: "20261211", base: nil, edition: .keyboard, input: .init(mode: .smart))
        let changed = try #require(store.active)
        #expect(changed.wanxiang?.installed == false && changed.wanxiang?.enabled == false)
        #expect(try store.yaml(KeyboardPackage.patchName) == user)
        await #expect(throws: SchemeError.grammarConflict) {
            try await store.save(KeyboardPackage.patchName, text: "patch:\n  \"grammar/language\": other\n", in: changed.id)
        }
        #expect(store.active?.id == changed.id)
        try await store.rollback()
        #expect(store.active?.id == active.id && store.active?.wanxiang?.enabled == true)
    }
}

extension EngineTests {
    @Test func folderImportPreservesPatchesAndExcludesLiveAndExecutableFiles() async throws {
        let root = URL.temporaryDirectory.appending(path: UUID().uuidString)
        let input = root.appending(path: "local")
        let files = FileManager.default
        defer { try? files.removeItem(at: root) }
        func put(_ name: String, _ value: String) throws {
            let url = input.appending(path: name)
            try files.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
            try Data(value.utf8).write(to: url)
        }
        try put("default.yaml", "config_version: '1'\nschema_list: [{schema: test}]\n")
        try put("test.schema.yaml", "schema: {schema_id: test, name: Test, version: '1'}\n")
        try put("cn_dicts/kept.txt", "synthetic")
        let excluded = ["userdb/info.txt", "test.userdb/info.txt", "test.userdb.txt", "sync/test.txt",
                        "installation.yaml", "user.yaml", "lua/remote.lua", "rime.lua", "build/old.yaml"]
        for name in excluded { try put(name, "blocked") }
        let store = SchemeStore(root: root.appending(path: "store"))
        try await store.installFolder(input)
        let first = try #require(store.active)
        #expect(first.version == nil && first.schemas.map(\.id) == ["test"])
        let destination = try #require(store.activeURL)
        for name in excluded { #expect(!files.fileExists(atPath: destination.appending(path: name).path)) }
        #expect(try String(contentsOf: destination.appending(path: "cn_dicts/kept.txt"), encoding: .utf8) == "synthetic")
        let custom = "patch:\n  menu/page_size: 6\n"
        try await store.save("default.custom.yaml", text: custom, in: first.id)
        try put("default.custom.yaml", "patch: {}\n")
        try await store.installFolder(input)
        #expect(try store.yaml("default.custom.yaml") == custom)
        let current = try #require(store.active)
        let alias = input.appending(path: "linked.txt")
        try files.createSymbolicLink(at: alias, withDestinationURL: input.appending(path: "cn_dicts/kept.txt"))
        await #expect(throws: SchemeError.invalidFolder) { try await store.installFolder(input) }
        try files.removeItem(at: alias)
        try files.linkItem(at: input.appending(path: "cn_dicts/kept.txt"), to: alias)
        await #expect(throws: SchemeError.invalidFolder) { try await store.installFolder(input) }
        try files.removeItem(at: alias)
        try put(SchemeArchive.instruction, "not a full scheme")
        await #expect(throws: SchemeError.incompatibleDelta) { try await store.installFolder(input) }
        try files.removeItem(at: input.appending(path: SchemeArchive.instruction))
        try put("huge.txt", "")
        let handle = try FileHandle(forWritingTo: input.appending(path: "huge.txt"))
        try handle.truncate(atOffset: UInt64(SchemeArchive.limit + 1))
        try handle.close()
        await #expect(throws: SchemeError.archiveTooLarge) { try await store.installFolder(input) }
        #expect(store.active?.id == current.id)
    }
}

@Test func downloadPreviewUsesEditionAndExactDeltaBaseline() throws {
    let snapshot = SchemeSnapshot(id: UUID(), version: "20261220", edition: .keyboard, schemas: [], edits: [])
    let release = FuyaoRimeRelease(tag_name: "v20261221", assets: [
        .init(name: "fuyaorime-keyboard-20261221.zip", size: 24, digest: nil),
        .init(name: "fuyaorime-keyboard-20261221-diff-from-20261220.zip", size: 10, digest: nil),
        .init(name: "fuyaorime-20261221.zip", size: 75, digest: nil),
        .init(name: "fuyaorime-model-20261221.zip", size: 51, digest: nil)
    ])
    let keyboard = try SchemeDownload(release: release, edition: .keyboard, snapshot: snapshot,
                                      input: .init(), modelOnly: false)
    #expect(keyboard.version == "20261221" && keyboard.deltaBytes == 10)
    #expect(keyboard.archiveBytes == 24 && keyboard.modelBytes == 51)
    let full = try SchemeDownload(release: release, edition: .full, snapshot: snapshot,
                                  input: .init(), modelOnly: false)
    #expect(full.archiveBytes == 75 && full.deltaBytes == nil && full.modelBytes == nil)
    #expect(throws: SchemeError.updateUnavailable) {
        try SchemeDownload(release: release, edition: .keyboard, snapshot: snapshot,
                           input: .init(), modelOnly: true)
    }
}
