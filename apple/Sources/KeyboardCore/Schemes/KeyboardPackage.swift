// SPDX-License-Identifier: LGPL-2.1-or-later
import CryptoKit
import Foundation

public enum SchemeEdition: String, Codable, Sendable {
    case full, keyboard

    public static func preferred(for installed: SchemeSnapshot?) -> Self {
        guard let installed else { return .keyboard }
        return installed.edition ?? .full
    }

    var prefix: String { self == .keyboard ? "fuyaorime-keyboard" : "fuyaorime" }
}

struct KeyboardPackage: Decodable {
    static let name = "fuyaorime-keyboard.json"
    static let model = "wanxiang-lts-zh-hans.gram"
    static let label = model + ".version"
    static let modelFiles = Set([model, label])

    let format: Int
    let variant: String
    let version: String
    let modelSha256: String
    let modelVersion: String

    static func checked(_ data: Data, version: String?) throws -> Self {
        guard let value = try? JSONDecoder().decode(Self.self, from: data), value.format == 1,
              value.variant == SchemeEdition.keyboard.rawValue, FuyaoRimeRelease.ordinal(value.version) != nil,
              version == nil || version == value.version, value.modelSha256.wholeMatch(of: /[0-9a-f]{64}/) != nil,
              (1...128).contains(value.modelVersion.utf8.count),
              value.modelVersion.rangeOfCharacter(from: .controlCharacters) == nil,
              value.modelVersion.trimmingCharacters(in: .whitespacesAndNewlines) == value.modelVersion
        else { throw SchemeError.invalidArchive }
        return value
    }

    static func digest(_ file: URL) throws -> String {
        let reader = try FileHandle(forReadingFrom: file)
        defer { try? reader.close() }
        var hash = SHA256()
        while let chunk = try reader.read(upToCount: 1 << 20) {
            try Task.checkCancellation()
            hash.update(data: chunk)
        }
        return hash.finalize().map { String(format: "%02x", $0) }.joined()
    }

    func installModel(in folder: URL, from previous: URL?, archive: URL?) throws {
        let files = FileManager.default
        let target = folder.appending(path: Self.model)
        let label = folder.appending(path: Self.label)
        if let archive {
            try SchemeArchive.extract(archive, to: folder, base: nil, version: nil, modelOnly: true)
            guard try label.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? Int.max <= 256,
                  try String(contentsOf: label, encoding: .utf8).trimmingCharacters(in: .whitespacesAndNewlines) == modelVersion
            else { throw SchemeError.invalidArchive }
        } else if !files.fileExists(atPath: target.path), let previous {
            let old = previous.appending(path: Self.model)
            if files.fileExists(atPath: old.path) {
                guard try old.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile == true else {
                    throw SchemeError.invalidArchive
                }
                try files.copyItem(at: old, to: target)
            }
        }
        guard files.fileExists(atPath: target.path), try target.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0 > 0,
              try Self.digest(target) == modelSha256 else {
            throw archive == nil ? SchemeError.missingModel : SchemeError.invalidArchive
        }
        // The model label may advance even when the binary is unchanged.
        try Data((modelVersion + "\n").utf8).write(to: label, options: .atomic)
    }
}
