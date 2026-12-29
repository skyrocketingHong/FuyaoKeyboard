import Foundation

struct FuyaoRimeRelease: Decodable, Sendable {
    let tag_name: String
    let assets: [Asset]

    struct Asset: Decodable, Sendable {
        let name: String
        let size: Int
        let digest: String?
    }

    static func ordinal(_ version: String) -> Int? {
        guard let match = version.wholeMatch(of: /([0-9]{8})(?:-v([1-9][0-9]{0,3}))?/),
              let day = Int(match.1) else { return nil }
        let date = DateComponents(calendar: .init(identifier: .gregorian), year: day / 10_000,
                                  month: day / 100 % 100, day: day % 100)
        guard date.isValidDate else { return nil }
        return day * 10_000 + (match.2.flatMap { Int($0) } ?? 1)
    }

    static func fetch(version: String? = nil) async throws -> Self {
        var endpoint = URL(string: "https://api.github.com/repos/skyrocketingHong/FuyaoRime/releases")!
        if let version {
            guard ordinal(version) != nil else { throw SchemeError.invalidArchive }
            endpoint.append(path: "tags/v" + version)
        } else { endpoint.append(path: "latest") }
        let (data, response) = try await URLSession.shared.data(from: endpoint)
        guard (response as? HTTPURLResponse)?.statusCode == 200, data.count <= 2 << 20 else {
            throw SchemeError.updateUnavailable
        }
        let release = try JSONDecoder().decode(Self.self, from: data)
        if let version, release.tag_name != "v" + version { throw SchemeError.updateUnavailable }
        return release
    }

    func available(after version: String?, switching: Bool = false) throws -> String? {
        let latest = String(tag_name.dropFirst())
        guard tag_name.hasPrefix("v"), let current = Self.ordinal(latest) else { throw SchemeError.updateUnavailable }
        if let version, let previous = Self.ordinal(version), previous > current || (!switching && previous == current) { return nil }
        return latest
    }

    func download(_ file: String) async throws -> URL {
        guard let asset = assets.first(where: { $0.name == file }), 0 < asset.size,
              asset.size <= SchemeArchive.limit + (32 << 20), let digest = asset.digest,
              digest.wholeMatch(of: /sha256:[a-f0-9]{64}/) != nil else { throw SchemeError.updateUnavailable }
        let url = URL(string: "https://github.com/skyrocketingHong/FuyaoRime/releases/download")!
            .appending(path: tag_name).appending(path: file)
        let (local, response) = try await URLSession.shared.download(from: url)
        do {
            guard (response as? HTTPURLResponse)?.statusCode == 200, response.url?.scheme == "https",
                  try local.resourceValues(forKeys: [.fileSizeKey]).fileSize == asset.size else {
                throw SchemeError.invalidArchive
            }
            let actual = try KeyboardPackage.digest(local)
            guard "sha256:" + actual == digest else { throw SchemeError.invalidArchive }
            return local
        } catch {
            try? FileManager.default.removeItem(at: local)
            throw error
        }
    }
}

extension SchemeStore {
    public func downloadWanxiang(for snapshot: SchemeSnapshot, input: InputConfiguration) async throws {
        guard let version = snapshot.wanxiang?.packageVersion, snapshot.edition == .keyboard else {
            throw SchemeError.missingModel
        }
        let release = try await FuyaoRimeRelease.fetch(version: version)
        let file = try await release.download("fuyaorime-model-\(version).zip")
        defer { try? FileManager.default.removeItem(at: file) }
        try await configure(input, for: snapshot.id, model: file)
    }

    @discardableResult
    public func update(edition requested: SchemeEdition? = nil, input: InputConfiguration? = nil) async throws -> Bool {
        let release = try await FuyaoRimeRelease.fetch()
        let snapshot = active
        let edition = requested ?? .preferred(for: snapshot)
        let local = snapshot?.version
        let switching = edition != .preferred(for: snapshot)
        guard let target = try release.available(after: local, switching: switching) else {
            if let snapshot, !switching {
                let desired = input ?? snapshot.input ?? .initial()
                if desired.usesWanxiang, snapshot.wanxiang?.installed == false,
                   snapshot.wanxiang?.packageVersion != nil {
                    try await downloadWanxiang(for: snapshot, input: desired)
                    return true
                }
                if desired != snapshot.input {
                    try await configure(desired, for: snapshot.id)
                    return true
                }
            }
            return false
        }
        func apply(_ name: String, base: String?) async throws {
            let file = try await release.download(name)
            defer { try? FileManager.default.removeItem(at: file) }
            do {
                try await install(file, version: target, base: base, edition: edition, input: input)
            } catch SchemeError.missingModel {
                try Task.checkCancellation()
                let model = try await release.download("fuyaorime-model-\(target).zip")
                defer { try? FileManager.default.removeItem(at: model) }
                try await install(file, version: target, base: base, edition: edition, model: model, input: input)
            }
        }
        let prefix = "\(edition.prefix)-\(target)"
        if !switching, let local, FuyaoRimeRelease.ordinal(local) != nil {
            do {
                try await apply("\(prefix)-diff-from-\(local).zip", base: local)
                return true
            } catch SchemeError.updateUnavailable, SchemeError.invalidArchive, SchemeError.incompatibleDelta,
                    SchemeError.archiveTooLarge, SchemeError.deploymentFailed {
                // A full archive can replace a bad delta, but cannot repair a
                // locked or unwritable store. Never download it on cancellation.
                try Task.checkCancellation()
            }
        }
        if edition == .keyboard && !release.assets.contains(where: { $0.name == "\(prefix).zip" }) {
            throw SchemeError.missingKeyboardEdition
        }
        try await apply("\(prefix).zip", base: nil)
        return true
    }
}
