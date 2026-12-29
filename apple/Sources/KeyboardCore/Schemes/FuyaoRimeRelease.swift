import CryptoKit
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

    static func latest() async throws -> Self {
        let endpoint = URL(string: "https://api.github.com/repos/skyrocketingHong/FuyaoRime/releases/latest")!
        let (data, response) = try await URLSession.shared.data(from: endpoint)
        guard (response as? HTTPURLResponse)?.statusCode == 200, data.count <= 2 << 20 else {
            throw SchemeError.updateUnavailable
        }
        return try JSONDecoder().decode(Self.self, from: data)
    }

    func available(after version: String?) throws -> String? {
        let latest = String(tag_name.dropFirst())
        guard tag_name.hasPrefix("v"), let current = Self.ordinal(latest) else { throw SchemeError.updateUnavailable }
        if let version, let previous = Self.ordinal(version), previous >= current { return nil }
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
            let reader = try FileHandle(forReadingFrom: local)
            defer { try? reader.close() }
            var hash = SHA256()
            while let chunk = try reader.read(upToCount: 1 << 20) {
                try Task.checkCancellation()
                hash.update(data: chunk)
            }
            let actual = hash.finalize().map { String(format: "%02x", $0) }.joined()
            guard "sha256:" + actual == digest else { throw SchemeError.invalidArchive }
            return local
        } catch {
            try? FileManager.default.removeItem(at: local)
            throw error
        }
    }
}

extension SchemeStore {
    @discardableResult
    public func update() async throws -> Bool {
        let release = try await FuyaoRimeRelease.latest()
        let local = active?.version
        guard let target = try release.available(after: local) else { return false }
        if let local, FuyaoRimeRelease.ordinal(local) != nil {
            do {
                let file = try await release.download("fuyaorime-\(target)-diff-from-\(local).zip")
                defer { try? FileManager.default.removeItem(at: file) }
                try await install(file, version: target, base: local)
                return true
            } catch SchemeError.updateUnavailable, SchemeError.invalidArchive, SchemeError.incompatibleDelta,
                    SchemeError.archiveTooLarge, SchemeError.deploymentFailed {
                // A full archive can replace a bad delta, but cannot repair a
                // locked or unwritable store. Never download it on cancellation.
                try Task.checkCancellation()
            }
        }
        let file = try await release.download("fuyaorime-\(target).zip")
        defer { try? FileManager.default.removeItem(at: file) }
        try await install(file, version: target, base: nil)
        return true
    }
}
