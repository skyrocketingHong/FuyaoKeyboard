import CRime
import Foundation

public enum RimeError: Error, Equatable {
    case engineBusy, unavailable, missingPlugin, missingConfiguration, deploymentFailed, syncFailed
}

public struct RimeSchema: Identifiable, Equatable, Codable, Sendable {
    public let id: String
    public let name: String
}

public struct RimeCandidate: Equatable, Sendable {
    public let index: Int
    public let text: String
    public let comment: String

    public init(index: Int, text: String, comment: String = "") {
        self.index = index
        self.text = text
        self.comment = comment
    }
}

public struct RimeState: Equatable, Sendable {
    public let preedit: String
    public let cursorUTF16: Int
    public let candidates: [RimeCandidate]
    public let page: Int
    /// Zero-based position within this page. Candidate indices are absolute.
    public let highlight: Int
    public let isLastPage: Bool

    public init(preedit: String = "", candidates: [RimeCandidate] = [], page: Int = 0,
                highlight: Int = 0, isLastPage: Bool = true, cursorByteOffset: Int? = nil) {
        self.preedit = preedit
        // librime indexes the formatted preedit in UTF-8 bytes. Apple clients
        // expect UTF-16 units, and a caret must not split a grapheme cluster.
        if let offset = cursorByteOffset, offset >= 0,
           let byte = preedit.utf8.index(preedit.startIndex, offsetBy: offset, limitedBy: preedit.endIndex),
           let caret = String.Index(byte, within: preedit) {
            cursorUTF16 = caret.utf16Offset(in: preedit)
        } else {
            cursorUTF16 = preedit.utf16.count
        }
        self.candidates = candidates
        self.page = page
        self.highlight = highlight
        self.isLastPage = isLastPage
    }
}

private func dataSize<T>(of type: T.Type) -> Int32 {
    Int32(MemoryLayout<T>.stride - MemoryLayout<Int32>.size)
}

private func api() -> RimeApi { rime_get_api().pointee }

private func initialize(shared: URL, user: URL, prebuilt: URL, deploying: Bool) throws {
    let api = api()
    guard api.data_size >= dataSize(of: RimeApi.self) else { throw RimeError.unavailable }
    let fileManager = FileManager.default
    if !fileManager.fileExists(atPath: user.path) {
        try fileManager.createDirectory(at: user, withIntermediateDirectories: true)
    }
    shared.path.withCString { source in
        user.path.withCString { writable in
            prebuilt.path.withCString { compiled in
                "rime.fuyaokeyboard".withCString { name in
                    "".withCString { empty in
                        var traits = RimeTraits()
                        traits.data_size = dataSize(of: RimeTraits.self)
                        traits.shared_data_dir = source
                        traits.user_data_dir = writable
                        traits.prebuilt_data_dir = compiled
                        if !deploying { traits.staging_dir = compiled }
                        traits.app_name = name
                        traits.min_log_level = 3
                        traits.log_dir = empty
                        api.setup(&traits)
                        api.initialize(&traits)
                        if deploying { api.deployer_initialize(&traits) }
                    }
                }
            }
        }
    }
    for plugin in ["lua", "octagram", "predict"] where api.find_module(plugin) == nil {
        api.finalize()
        throw RimeError.missingPlugin
    }
}

private func schemas() -> [RimeSchema] {
    var list = RimeSchemaList()
    guard api().get_schema_list(&list) != 0 else { return [] }
    defer { api().free_schema_list(&list) }
    return UnsafeBufferPointer(start: list.list, count: list.size).map {
        RimeSchema(id: String(cString: $0.schema_id), name: String(cString: $0.name))
    }
}

private func deployWorkspace(shared: URL, user: URL) throws -> [RimeSchema] {
    try initialize(shared: shared, user: user, prebuilt: shared.appending(path: "build"), deploying: true)
    defer { api().finalize() }
    guard api().deploy() != 0 else { throw RimeError.deploymentFailed }
    let list = schemas()
    guard !list.isEmpty else { throw RimeError.missingConfiguration }
    return list
}

/// librime keeps its service and deployment state in process-wide singletons.
/// The main actor owns it, except during an exclusive background deployment.
@MainActor
public final class RimeEngine {
    public static let shared = RimeEngine()

    public nonisolated static var openCCDirectory: URL {
        Bundle.module.resourceURL!.appending(path: "opencc")
    }

    public nonisolated static var scriptDirectory: URL {
        Bundle.module.resourceURL!.appending(path: "Notices/lua")
    }

    private struct Configuration: Equatable {
        let shared: URL
        let user: URL
        let prebuilt: URL
        let learning: Bool
    }

    private var configuration: Configuration?
    private var readOnlyUser: URL?
    private var deploying = false
    fileprivate var generation = 0
    fileprivate var sessions = 0
    public var isIdle: Bool { !deploying && sessions == 0 }
    fileprivate var installed: [RimeSchema] = []

    private init() {}

    public func start(shared: URL, user: URL, prebuilt: URL? = nil, learningEnabled: Bool = false) throws {
        guard !deploying else { throw RimeError.engineBusy }
        let files = FileManager.default
        let sourceBuild = shared.appending(path: "build")
        let compiled = prebuilt ?? (files.fileExists(atPath: sourceBuild.appending(path: "default.yaml").path)
            ? sourceBuild : user.appending(path: "build"))
        let next = Configuration(shared: shared, user: user, prebuilt: compiled, learning: learningEnabled)
        guard configuration != next else { return }
        stop()
        guard files.fileExists(atPath: compiled.appending(path: "default.yaml").path) else {
            throw RimeError.missingConfiguration
        }
        // Rime has no universal no-learning switch. Never open the real user DB
        // in this mode, and deny creation of ephemeral DBs as well.
        if !learningEnabled {
            let directory = files.temporaryDirectory.appending(path: "Rime-" + UUID().uuidString)
            try files.createDirectory(at: directory, withIntermediateDirectories: true,
                                      attributes: [.posixPermissions: 0o500])
            readOnlyUser = directory
        }
        do {
            try initialize(shared: shared, user: readOnlyUser ?? user, prebuilt: compiled, deploying: false)
            configuration = next
            if learningEnabled {
                // LevelDB stamps the installation ID on first open. Resolve it
                // before any session can create a personal dictionary.
                api().deployer_initialize(nil)
                guard api().run_task("installation_update") != 0 else { throw RimeError.syncFailed }
            }
            installed = schemas()
            guard !installed.isEmpty else { throw RimeError.missingConfiguration }
        } catch {
            stop()
            throw error
        }
    }

    /// Read the actual compiled grammar with librime's YAML parser. A successful
    /// deploy alone does not prove that a particular patch took effect.
    public func compiledGrammar(in schema: URL) throws -> String? {
        guard !deploying else { throw RimeError.engineBusy }
        let yaml = try String(contentsOf: schema, encoding: .utf8)
        var config = RimeConfig()
        guard api().config_init(&config) != 0 else { throw RimeError.unavailable }
        defer { _ = api().config_close(&config) }
        guard !yaml.utf8.contains(0), api().config_load_string(&config, yaml) != 0 else {
            throw RimeError.missingConfiguration
        }
        return api().config_get_cstring(&config, "grammar/language").map { String(cString: $0) }
    }

    public func validateYAML(_ text: String) throws {
        guard !deploying else { throw RimeError.engineBusy }
        var config = RimeConfig()
        guard api().config_init(&config) != 0 else { throw RimeError.unavailable }
        defer { _ = api().config_close(&config) }
        guard !text.utf8.contains(0), api().config_load_string(&config, text) != 0 else {
            throw RimeError.missingConfiguration
        }
    }

    public func makeSession() throws -> RimeSession {
        guard configuration != nil else { throw RimeError.unavailable }
        let handle = api().create_session()
        guard handle != 0 else { throw RimeError.unavailable }
        sessions += 1
        return RimeSession(id: handle, generation: generation)
    }

    public func stop() {
        if configuration != nil {
            generation &+= 1
            sessions = 0
            api().finalize()
            configuration = nil
            installed = []
        }
        if let readOnlyUser {
            try? FileManager.default.removeItem(at: readOnlyUser)
            self.readOnlyUser = nil
        }
    }

    @discardableResult
    public func deploy(shared: URL, user: URL) throws -> [RimeSchema] {
        guard !deploying else { throw RimeError.engineBusy }
        stop()
        return try deployWorkspace(shared: shared, user: user)
    }

    @discardableResult
    public func deployAsync(shared: URL, user: URL) async throws -> [RimeSchema] {
        guard !deploying else { throw RimeError.engineBusy }
        stop()
        deploying = true
        defer { deploying = false }
        return try await Task.detached(priority: .userInitiated) {
            try deployWorkspace(shared: shared, user: user)
        }.value
    }

    #if os(macOS)
    /// Reload the installation before opening a session under a new ID. Keep
    /// the IME's database and sync directory local to its own user workspace.
    package func reloadInstallation(user: URL, device: String) throws {
        guard isIdle else { throw RimeError.engineBusy }
        guard configuration?.learning == true, configuration?.user.path == user.path else {
            throw RimeError.unavailable
        }
        let api = api()
        guard api.run_task("installation_update") != 0, let id = api.get_user_id(),
              String(validatingCString: id) == device else { throw RimeError.syncFailed }
        var path = [CChar](repeating: 0, count: Int(PATH_MAX))
        api.get_user_data_sync_dir(&path, path.count)
        let expected = user.appending(path: "sync").appending(path: device).path
        let actual = path.withUnsafeBytes { String(validating: $0.prefix { $0 != 0 }, as: UTF8.self) }
        guard path.last == 0, actual == expected else { throw RimeError.syncFailed }
    }
    #endif

    /// Sync closes all sessions. Use the task results, not the scheduling receipt.
    public func syncUserData() throws {
        guard configuration?.learning == true else { throw RimeError.unavailable }
        let api = api()
        generation &+= 1
        sessions = 0
        api.cleanup_all_sessions()
        guard api.run_task("user_dict_sync") != 0 else {
            throw RimeError.syncFailed
        }
    }
}

@MainActor
public final class RimeSession {
    private var id: RimeSessionId
    private let generation: Int

    fileprivate init(id: RimeSessionId, generation: Int) {
        self.id = id
        self.generation = generation
    }

    // Rime uses a pointer as the session ID, which may be reused after a restart.
    public var isValid: Bool { id != 0 && generation == RimeEngine.shared.generation }
    public var schemas: [RimeSchema] { isValid ? RimeEngine.shared.installed : [] }

    isolated deinit { close() }

    public func close() {
        if isValid {
            _ = api().destroy_session(id)
            RimeEngine.shared.sessions -= 1
        }
        id = 0
    }

    public var schemaID: String {
        var buffer = [CChar](repeating: 0, count: 257)
        guard isValid, api().get_current_schema(id, &buffer, 256) != 0 else { return "" }
        return buffer.withUnsafeBufferPointer { String(cString: $0.baseAddress!) }
    }

    @discardableResult
    public func selectSchema(_ schema: String) -> Bool {
        schemas.contains { $0.id == schema } && api().select_schema(id, schema) != 0
    }

    public func option(_ name: String) -> Bool { isValid && api().get_option(id, name) != 0 }

    public func setOption(_ name: String, enabled: Bool) {
        if isValid { api().set_option(id, name, enabled ? 1 : 0) }
    }

    public var rawInput: String {
        guard isValid, let text = api().get_input(id) else { return "" }
        return String(cString: text)
    }

    public var caret: Int { isValid ? api().get_caret_pos(id) : 0 }

    public func setCaret(_ position: Int) {
        if isValid { api().set_caret_pos(id, min(rawInput.utf8.count, max(0, position))) }
    }

    @discardableResult
    public func setInput(_ input: String) -> Bool {
        isValid && !input.utf8.contains(0) && api().set_input(id, input) != 0
    }

    @discardableResult
    public func process(key: Int32, modifiers: Int32 = 0) -> Bool {
        isValid && api().process_key(id, key, modifiers) != 0
    }

    @discardableResult
    public func select(index: Int) -> Bool {
        isValid && index >= 0 && api().select_candidate(id, index) != 0
    }

    @discardableResult
    public func highlight(index: Int) -> Bool {
        isValid && index >= 0 && api().highlight_candidate(id, index) != 0
    }

    @discardableResult
    public func delete(index: Int) -> Bool {
        isValid && index >= 0 && api().delete_candidate(id, index) != 0
    }

    @discardableResult
    public func changePage(backward: Bool) -> Bool {
        isValid && api().change_page(id, backward ? 1 : 0) != 0
    }

    /// Read consecutive absolute candidate IDs without moving the active page or selection.
    public func candidates(from start: Int, limit: Int) -> [RimeCandidate] {
        guard isValid, limit > 0, start >= 0, start < Int(Int32.max) else { return [] }
        let api = api()
        var iterator = RimeCandidateListIterator()
        guard api.candidate_list_from_index(id, &iterator, Int32(start)) != 0 else { return [] }
        defer { api.candidate_list_end(&iterator) }
        var words = [RimeCandidate]()
        let count = min(limit, Int(Int32.max) - start)
        while words.count < count, api.candidate_list_next(&iterator) != 0 {
            let index = Int(iterator.index)
            guard index == start + words.count, let text = iterator.candidate.text else { break }
            // The iterator owns these strings until the next call to next/end.
            words.append(RimeCandidate(index: index, text: String(cString: text),
                                       comment: iterator.candidate.comment.map { String(cString: $0) } ?? ""))
        }
        return words
    }

    public func clear() {
        if isValid { api().clear_composition(id) }
    }

    public func takeCommit() -> String? {
        var commit = RimeCommit()
        commit.data_size = dataSize(of: RimeCommit.self)
        guard isValid, api().get_commit(id, &commit) != 0 else { return nil }
        defer { _ = api().free_commit(&commit) }
        return String(cString: commit.text)
    }

    /// An injected candidate replaces the entire preedit. Reject a partially
    /// selected prefix or an untranslated suffix, even when the caret is last.
    public var completeCandidate: String? {
        guard isValid, !rawInput.isEmpty, caret == rawInput.utf8.count else { return nil }
        var preview = RimeCandidatePreview()
        preview.data_size = dataSize(of: RimeCandidatePreview.self)
        guard api().get_candidate_preview(id, &preview) != 0 else { return nil }
        defer { _ = api().free_candidate_preview(&preview) }
        guard preview.text_before_selection?.pointee ?? 0 == 0,
              preview.text_after_selection?.pointee ?? 0 == 0,
              let text = preview.selected_text else { return nil }
        return String(cString: text)
    }

    public func state() -> RimeState {
        var context = RimeContext()
        context.data_size = dataSize(of: RimeContext.self)
        guard isValid, api().get_context(id, &context) != 0 else { return RimeState() }
        defer { _ = api().free_context(&context) }
        let menu = context.menu
        let base = Int(menu.page_no) * Int(menu.page_size)
        let candidates = UnsafeBufferPointer(start: menu.candidates, count: Int(menu.num_candidates))
            .enumerated().map { offset, candidate in
                RimeCandidate(index: base + offset, text: String(cString: candidate.text),
                              comment: candidate.comment.map { String(cString: $0) } ?? "")
            }
        return RimeState(preedit: context.composition.preedit.map { String(cString: $0) } ?? "",
                         candidates: candidates, page: Int(menu.page_no),
                         highlight: Int(menu.highlighted_candidate_index),
                         isLastPage: candidates.isEmpty || menu.is_last_page != 0,
                         cursorByteOffset: Int(context.composition.cursor_pos))
    }
}
