import Foundation
import RimeKit

public enum SchemeError: Error {
    case unreadableArchive, invalidArchive, archiveTooLarge, missingDefault, incompatibleDelta
    case storageUnavailable, insufficientSpace, updateUnavailable, deploymentBusy
    case grammarConflict, requiresSettings, invalidFolder
    case missingKeyboardEdition, missingModel, missingSnapshot, invalidEdit, engineUnavailable, deploymentFailed

    static func storage(_ error: any Error) -> Self {
        let causes = [error] + (error as NSError).underlyingErrors
        for cause in causes {
            switch cause {
            case CocoaError.fileWriteOutOfSpace, POSIXError.ENOSPC, POSIXError.EDQUOT:
                return .insufficientSpace
            default: continue
            }
        }
        return .storageUnavailable
    }
}

public struct SchemeSnapshot: Sendable, Codable {
    public let id: UUID
    public let version: String?
    // Snapshots written before separate editions used the full archive.
    public let edition: SchemeEdition?
    public let schemas: [RimeSchema]
    public let edits: Set<String>
    public internal(set) var input: InputConfiguration?
    public internal(set) var wanxiang: WanxiangStatus?
}

/// Only the pointer file changes in place. Readers never see a partially built
/// dictionary, including when a host terminates during an update.
public struct SchemeStore: Sendable {
    public static let shared = SchemeStore(root: KeyboardStorage.sharedRoot.appending(path: "Schemes"))
    public static var current: URL? { shared.activeURL }
    private let root: URL
    private var files: FileManager { .default }

    init(root: URL) { self.root = root }

    private struct Index: Codable {
        var active: SchemeSnapshot
        var previous: SchemeSnapshot?
    }

    private var pointer: URL { root.appending(path: "index.json") }
    private func source(_ id: UUID) -> URL { root.appending(path: id.uuidString) }
    private func valid(_ snapshot: SchemeSnapshot) throws -> Bool {
        let path = source(snapshot.id).appending(path: "build/default.yaml").path
        var info = stat()
        if lstat(path, &info) == 0 { return info.st_mode & S_IFMT == S_IFREG }
        if errno == ENOENT { return false }
        throw POSIXError(.init(rawValue: errno) ?? .EIO)
    }

    private func readIndex() throws -> Index? {
        let data: Data
        do { data = try Data(contentsOf: pointer) }
        catch CocoaError.fileReadNoSuchFile { return nil }
        guard let saved = try? JSONDecoder().decode(Index.self, from: data) else { throw SchemeError.missingSnapshot }
        if try valid(saved.active) { return saved }
        guard let previous = saved.previous, try valid(previous) else { throw SchemeError.missingSnapshot }
        return Index(active: previous)
    }

    public var active: SchemeSnapshot? { try? readIndex()?.active }
    var activeURL: URL? { active.map { source($0.id) } }
    var runtime: SchemeRuntime {
        let current = active
        return SchemeRuntime(folder: current.map { source($0.id) }, input: current?.input)
    }
    public var input: InputConfiguration { active?.input ?? .initial() }
    public var canRollback: Bool {
        guard let previous = try? readIndex()?.previous else { return false }
        return (try? valid(previous)) == true
    }

    private func write(_ value: Index) throws {
        try JSONEncoder().encode(value).write(to: pointer, options: .atomic)
    }

    private func transaction(_ body: (Index?) async throws -> Void) async throws {
        try Task.checkCancellation()
        do {
            try files.createDirectory(at: root, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
            let lock = open(root.appending(path: ".install.lock").path, O_CREAT | O_RDWR | O_NOFOLLOW | O_CLOEXEC, 0o600)
            guard lock >= 0 else { throw POSIXError(.init(rawValue: errno) ?? .EIO) }
            defer { close(lock) }
            guard flock(lock, LOCK_EX | LOCK_NB) == 0 else {
                if errno == EWOULDBLOCK { throw SchemeError.deploymentBusy }
                throw POSIXError(.init(rawValue: errno) ?? .EIO)
            }
            // A terminated writer may leave an unpublished directory. Never
            // prune snapshots if the index or the active scheme is unreadable.
            let saved = try readIndex()
            try removeUnpublishedSnapshots(keeping: saved)
            try await body(saved)
        } catch CocoaError.userCancelled {
            throw CancellationError()
        } catch let error where error is CocoaError || error is POSIXError {
            throw SchemeError.storage(error)
        } catch RimeError.engineBusy {
            throw SchemeError.deploymentBusy
        } catch RimeError.unavailable, RimeError.missingPlugin {
            throw SchemeError.engineUnavailable
        } catch is RimeError {
            throw SchemeError.deploymentFailed
        }
    }

    private func removeUnpublishedSnapshots(keeping saved: Index?) throws {
        for item in try files.contentsOfDirectory(at: root, includingPropertiesForKeys: nil) {
            let name = item.lastPathComponent
            guard let id = UUID(uuidString: name), id != saved?.active.id, id != saved?.previous?.id else { continue }
            try files.removeItem(at: item)
        }
    }

    public func rollback() async throws {
        try await transaction { saved in
            guard let saved, let previous = saved.previous, try valid(previous) else {
                throw SchemeError.missingSnapshot
            }
            try Task.checkCancellation()
            try write(Index(active: previous, previous: saved.active))
        }
    }

    public var editableFiles: [String] {
        guard let activeURL, let names = try? files.contentsOfDirectory(atPath: activeURL.path) else { return [] }
        let list = names.filter { name in
            name.hasSuffix(".yaml") && !name.hasSuffix(".dict.yaml") &&
            ((try? activeURL.appending(path: name).resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? Int.max) <= 1 << 20
        }
        return Set(list + ["default.custom.yaml"]).sorted()
    }

    public func yaml(_ name: String) throws -> String {
        guard editableFiles.contains(name), let activeURL else { throw SchemeError.invalidEdit }
        let url = activeURL.appending(path: name)
        if !files.fileExists(atPath: url.path) { return "patch:\n" }
        return try String(contentsOf: url, encoding: .utf8)
    }

    public func save(_ name: String, text: String, in snapshot: UUID) async throws {
        try await transaction { saved in
            guard let old = saved?.active, old.id == snapshot, editableFiles.contains(name) else {
                throw SchemeError.invalidEdit
            }
            guard !text.isEmpty, text.utf8.count <= 1 << 20, !text.utf8.contains(0) else {
                throw SchemeError.deploymentFailed
            }
            try await RimeEngine.shared.validateYAML(text)
            try await stage(replacing: old, copyFiles: true, version: old.version,
                            edits: old.edits.union([name])) { folder in
                try Data(text.utf8).write(to: folder.appending(path: name), options: .atomic)
            }
        }
    }

    public func installFolder(_ folder: URL, input: InputConfiguration? = nil) async throws {
        try await install(folder, version: nil, base: nil, input: input, directory: true)
    }

    public func installPair(_ first: URL, _ second: URL, input: InputConfiguration? = nil) async throws {
        if SchemeArchive.containsModel(first) { try await install(second, model: first, input: input) }
        else { try await install(first, model: second, input: input) }
    }

    public func install(_ archive: URL, model: URL? = nil, input: InputConfiguration? = nil) async throws {
        if model == nil, SchemeArchive.containsModel(archive) {
            guard let old = active else { throw SchemeError.missingSnapshot }
            try await configure(input ?? old.input ?? .initial(), for: old.id, model: archive)
        } else {
            try await install(archive, version: nil, base: nil, model: model, input: input)
        }
    }

    /// Menu-only changes may update the prediction preference atomically, but
    /// heavy Rime deployment always belongs to the settings application.
    public func configure(_ choice: InputConfiguration, for id: UUID?, model: URL? = nil,
                          mayDeploy: Bool = true) async throws {
        try await transaction { saved in
            guard saved?.active.id == id else { throw SchemeError.invalidEdit }
            guard let previous = saved?.active else {
                guard model == nil else { throw SchemeError.missingSnapshot }
                let defaults = KeyboardStorage.defaults
                defaults.set(choice.optionalWanxiang, forKey: "optionalWanxiang")
                defaults.set(choice.mode.rawValue, forKey: "predictionMode")
                return
            }
            if model == nil, previous.input != nil,
               previous.wanxiang.map({ $0.enabled == (choice.usesWanxiang && $0.installed) }) ?? true {
                var updated = previous
                updated.input = choice
                try Task.checkCancellation()
                try write(Index(active: updated, previous: saved?.previous))
                return
            }
            guard mayDeploy else { throw SchemeError.requiresSettings }
            try await stage(replacing: previous, copyFiles: true, version: previous.version,
                            edits: previous.edits, input: choice, model: model) { _ in }
        }
    }

    func install(_ archive: URL, version: String?, base: String?, edition: SchemeEdition? = nil,
                 model: URL? = nil, input: InputConfiguration? = nil, directory: Bool = false) async throws {
        try await transaction { saved in
            let previous = saved?.active
            let sameEdition = (edition ?? .full) == (previous?.edition ?? .full)
            guard base == nil || (sameEdition && base == previous?.version) else { throw SchemeError.incompatibleDelta }
            if let version {
                guard let after = FuyaoRimeRelease.ordinal(version) else { throw SchemeError.invalidArchive }
                if let local = previous?.version, let before = FuyaoRimeRelease.ordinal(local),
                   before > after || (sameEdition && before == after) { throw SchemeError.incompatibleDelta }
            }
            let edits = previous?.edits ?? []
            try await stage(replacing: previous, copyFiles: base != nil, version: version, edits: edits,
                            input: input, model: model, online: version != nil) { folder in
                let package = try directory ? SchemeArchive.copyFolder(archive, to: folder)
                    : SchemeArchive.extract(archive, to: folder, base: base, version: version)
                let actual: SchemeEdition = package == nil ? .full : .keyboard
                guard (edition == nil || edition == actual), (model == nil || package != nil),
                      base == nil || (previous?.edition ?? .full) == actual else { throw SchemeError.invalidArchive }
                if let previous {
                    for name in edits {
                        guard BackupZIP.validSegment(name), name.hasSuffix(".yaml") else { throw SchemeError.invalidEdit }
                        let bytes = try Data(contentsOf: source(previous.id).appending(path: name))
                        try bytes.write(to: folder.appending(path: name), options: .atomic)
                    }
                }
            }
        }
    }

    private func stage(replacing previous: SchemeSnapshot?, copyFiles: Bool, version: String?, edits: Set<String>,
                       input requested: InputConfiguration? = nil, model: URL? = nil, online: Bool = false,
                       apply: (URL) throws -> Void) async throws {
        let id = UUID()
        let folder = source(id)
        let build = folder.appending(path: "build")
        let staging = folder.appending(path: ".deploy")
        try files.createDirectory(at: folder, withIntermediateDirectories: false)
        var published = false
        defer { if !published { try? files.removeItem(at: folder) } }
        if copyFiles, let previous {
            let original = source(previous.id)
            for item in try files.contentsOfDirectory(at: original, includingPropertiesForKeys: nil) {
                let name = item.lastPathComponent
                guard !["build", "lua"].contains(name) else { continue }
                try files.copyItem(at: item, to: folder.appending(path: name))
            }
            let reverse = original.appending(path: "build/zdict.reverse.bin")
            if files.fileExists(atPath: reverse.path) {
                try files.createDirectory(at: build, withIntermediateDirectories: true)
                try files.copyItem(at: reverse, to: build.appending(path: "zdict.reverse.bin"))
            }
        }
        try apply(folder)
        let input = requested ?? previous?.input ?? .initial()
        let package = try KeyboardPackage.read(in: folder, version: version)
        guard package != nil || model == nil else { throw SchemeError.invalidArchive }
        try package?.installModel(in: folder, from: previous.map { source($0.id) }, archive: model,
                                  allowMissing: !online || !input.usesWanxiang)
        let grammar = try KeyboardPackage.prepareGrammar(in: folder, package: package, input: input)
        let scripts = folder.appending(path: "lua")
        try files.copyItem(at: RimeEngine.scriptDirectory, to: scripts)
        // Full packages reference this filter. The keyboard generates conversions
        // itself, including when a third-party schema is in use.
        let passthrough = "return function(input) for candidate in input:iter() do yield(candidate) end end"
        try Data(passthrough.utf8).write(to: scripts.appending(path: "fuyao_smart.lua"), options: .withoutOverwriting)
        let openCC = folder.appending(path: "opencc")
        try files.createDirectory(at: openCC, withIntermediateDirectories: true)
        for file in try files.contentsOfDirectory(at: RimeEngine.openCCDirectory, includingPropertiesForKeys: nil) {
            let target = openCC.appending(path: file.lastPathComponent)
            if !files.fileExists(atPath: target.path) { try files.copyItem(at: file, to: target) }
        }
        try Task.checkCancellation()
        let schemas = try await RimeEngine.shared.deployAsync(shared: folder, user: staging)
        let compiled = staging.appending(path: "build")
        try files.createDirectory(at: build, withIntermediateDirectories: true)
        for item in try files.contentsOfDirectory(at: compiled, includingPropertiesForKeys: [.isRegularFileKey]) {
            guard try item.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile == true else {
                throw SchemeError.deploymentFailed
            }
            let target = build.appending(path: item.lastPathComponent)
            if files.fileExists(atPath: target.path) { try files.removeItem(at: target) }
            try files.moveItem(at: item, to: target)
        }
        try files.removeItem(at: staging)
        if let grammar {
            let schema = build.appending(path: "fuyao_rime.schema.yaml")
            let actual = try await RimeEngine.shared.compiledGrammar(in: schema)
            guard actual == (grammar.enabled ? KeyboardPackage.language : nil) else {
                throw SchemeError.grammarConflict
            }
        }
        let next = SchemeSnapshot(id: id, version: version, edition: package == nil ? .full : .keyboard,
                                  schemas: schemas, edits: edits, input: input, wanxiang: grammar)
        guard try valid(next), Set(schemas.map(\.id)).count == schemas.count,
              schemas.allSatisfy({ schema in
                  BackupZIP.validSegment(schema.id) &&
                  files.fileExists(atPath: build.appending(path: schema.id + ".schema.yaml").path)
              }) else { throw SchemeError.deploymentFailed }
        try Task.checkCancellation()
        try write(Index(active: next, previous: previous))
        published = true
    }
}
