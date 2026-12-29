import Foundation
import RimeKit
import ZIPFoundation

public enum SchemeError: Error {
    case invalidArchive, incompatibleDelta, updateUnavailable, deploymentBusy, missingSnapshot, invalidEdit
}

public struct SchemeSnapshot: Sendable, Codable {
    public let id: UUID
    public let version: String?
    public let schemas: [RimeSchema]
    public let edits: Set<String>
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
    private func valid(_ snapshot: SchemeSnapshot) -> Bool {
        files.fileExists(atPath: source(snapshot.id).appending(path: "build/default.yaml").path)
    }
    private var index: Index? {
        guard let data = try? Data(contentsOf: pointer), let saved = try? JSONDecoder().decode(Index.self, from: data)
        else { return nil }
        if valid(saved.active) { return saved }
        guard let previous = saved.previous, valid(previous) else { return nil }
        return Index(active: previous)
    }

    public var active: SchemeSnapshot? { index?.active }
    var activeURL: URL? { active.map { source($0.id) } }
    public var canRollback: Bool { index?.previous.map(valid) == true }

    private func write(_ value: Index) throws {
        try JSONEncoder().encode(value).write(to: pointer, options: .atomic)
    }

    private func transaction<T: Sendable>(_ body: () async throws -> T) async throws -> T {
        try files.createDirectory(at: root, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
        let lock = open(root.appending(path: ".install.lock").path, O_CREAT | O_RDWR | O_NOFOLLOW, 0o600)
        guard lock >= 0 else { throw CocoaError(.fileWriteNoPermission) }
        defer { close(lock) }
        guard flock(lock, LOCK_EX | LOCK_NB) == 0 else { throw SchemeError.deploymentBusy }
        // A terminated writer may leave an unpublished directory. Never remove
        // anything if a previously existing index can no longer be decoded.
        let saved = index
        if saved == nil && files.fileExists(atPath: pointer.path) { throw SchemeError.missingSnapshot }
        for item in try files.contentsOfDirectory(at: root, includingPropertiesForKeys: nil) {
            let name = item.lastPathComponent
            guard let id = UUID(uuidString: name), id != saved?.active.id, id != saved?.previous?.id else { continue }
            try files.removeItem(at: item)
        }
        return try await body()
    }

    public func rollback() async throws {
        try await transaction {
            guard let saved = index, let previous = saved.previous, valid(previous) else {
                throw SchemeError.missingSnapshot
            }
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
        try await transaction {
            guard let old = active, old.id == snapshot, editableFiles.contains(name),
                  !text.isEmpty, text.utf8.count <= 1 << 20, !text.utf8.contains(0) else {
                throw SchemeError.invalidEdit
            }
            try await RimeEngine.shared.validateYAML(text)
            try await stage(copy: old, version: old.version, edits: old.edits.union([name])) { folder in
                try Data(text.utf8).write(to: folder.appending(path: name), options: .atomic)
            }
        }
    }

    public func install(_ archive: URL) async throws {
        try await install(archive, version: nil, base: nil)
    }

    func install(_ archive: URL, version: String?, base: String?) async throws {
        try await transaction {
            let previous = active
            guard base == nil || base == previous?.version else { throw SchemeError.incompatibleDelta }
            if let version, let local = previous?.version, let before = FuyaoRimeRelease.ordinal(local),
               let after = FuyaoRimeRelease.ordinal(version), before >= after { throw SchemeError.incompatibleDelta }
            let edits = previous?.edits ?? []
            try await stage(copy: base == nil ? nil : previous, version: version, edits: edits) { folder in
                try SchemeArchive.extract(archive, to: folder, base: base, version: version)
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

    private func stage(copy old: SchemeSnapshot?, version: String?, edits: Set<String>,
                       apply: (URL) throws -> Void) async throws {
        let id = UUID()
        let folder = source(id)
        let build = folder.appending(path: "build")
        let staging = folder.appending(path: ".deploy")
        try files.createDirectory(at: folder, withIntermediateDirectories: false)
        var published = false
        defer { if !published { try? files.removeItem(at: folder) } }
        if let old {
            let original = source(old.id)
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
        try files.copyItem(at: RimeEngine.scriptDirectory, to: folder.appending(path: "lua"))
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
                throw SchemeError.invalidArchive
            }
            let target = build.appending(path: item.lastPathComponent)
            if files.fileExists(atPath: target.path) { try files.removeItem(at: target) }
            try files.moveItem(at: item, to: target)
        }
        try files.removeItem(at: staging)
        let next = SchemeSnapshot(id: id, version: version, schemas: schemas, edits: edits)
        guard valid(next), Set(schemas.map(\.id)).count == schemas.count,
              schemas.allSatisfy({ schema in
                  BackupZIP.validSegment(schema.id) &&
                  files.fileExists(atPath: build.appending(path: schema.id + ".schema.yaml").path)
              }) else { throw SchemeError.invalidArchive }
        try Task.checkCancellation()
        try write(Index(active: next, previous: active))
        published = true
    }
}
