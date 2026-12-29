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
    let modelOptional: Bool?
    let modelBytes: Int?

    static func read(in folder: URL, version: String?) throws -> Self? {
        let url = folder.appending(path: name)
        guard FileManager.default.fileExists(atPath: url.path) else { return nil }
        guard try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? Int.max <= 16 << 10 else {
            throw SchemeError.invalidArchive
        }
        return try checked(Data(contentsOf: url), version: version)
    }

    static func checked(_ data: Data, version: String?) throws -> Self {
        guard let value = try? JSONDecoder().decode(Self.self, from: data), value.format == 1,
              value.variant == SchemeEdition.keyboard.rawValue, FuyaoRimeRelease.ordinal(value.version) != nil,
              version == nil || version == value.version, value.modelSha256.wholeMatch(of: /[0-9a-f]{64}/) != nil,
              value.modelOptional != true || value.modelBytes != nil,
              value.modelBytes.map({ (1...SchemeArchive.limit).contains($0) }) ?? true,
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

    func installModel(in folder: URL, from previous: URL?, archive: URL?, allowMissing: Bool) throws {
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
        let present = files.fileExists(atPath: target.path)
        let size = present ? try target.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0 : 0
        guard size > 0, modelBytes == nil || size == modelBytes, try Self.digest(target) == modelSha256 else {
            if archive != nil { throw SchemeError.invalidArchive }
            guard modelOptional == true && allowMissing else { throw SchemeError.missingModel }
            // A previous release may carry different weights. Remove only the
            // staged copy. The live edition and its rollback point stay intact.
            if present { try files.removeItem(at: target) }
            if files.fileExists(atPath: label.path) { try files.removeItem(at: label) }
            return
        }
        // The model label may advance even when the binary is unchanged.
        try Data((modelVersion + "\n").utf8).write(to: label, options: .atomic)
    }
}

extension KeyboardPackage {
    static let language = "wanxiang-lts-zh-hans"
    static let patchName = "fuyao_rime.custom.yaml"

    /// Only toggle the known, top-level Fuyao line. Leave unrelated YAML,
    /// encoding, comments, and any custom grammar completely untouched.
    static func prepareGrammar(in folder: URL, package: KeyboardPackage?,
                               input: InputConfiguration) throws -> WanxiangStatus? {
        let files = FileManager.default
        let patch = folder.appending(path: patchName)
        let expected = package?.modelOptional == true
        let modelURL = folder.appending(path: model)
        let installed = files.fileExists(atPath: modelURL.path)
        guard files.fileExists(atPath: folder.appending(path: "fuyao_rime.schema.yaml").path),
              files.fileExists(atPath: patch.path),
              installed || package != nil else {
            if expected { throw SchemeError.grammarConflict }
            return nil
        }
        guard try patch.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? Int.max <= 1 << 20 else {
            throw SchemeError.grammarConflict
        }
        var text = try String(contentsOf: patch, encoding: .utf8)
        let pattern = /(?m)^  (# )?"grammar\/language": "wanxiang-lts-zh-hans"(?=[ \t]*(?:#.*)?$)/
        let matches = text.matches(of: pattern)
        guard matches.count == 1, let match = matches.first else {
            if expected { throw SchemeError.grammarConflict }
            return nil
        }
        let enabled = input.usesWanxiang && installed
        if enabled == (match.1 != nil) {
            let line = "  " + (enabled ? "" : "# ") + "\"grammar/language\": \"\(language)\""
            text.replaceSubrange(match.range, with: line)
            try Data(text.utf8).write(to: patch, options: .atomic)
        }
        let size = installed ? try modelURL.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0 : 0
        guard !installed || size > 0 else { throw SchemeError.invalidArchive }
        let labelURL = folder.appending(path: label)
        var version = package?.modelVersion ?? ""
        if version.isEmpty, files.fileExists(atPath: labelURL.path),
           try labelURL.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? Int.max <= 256 {
            version = try String(contentsOf: labelURL, encoding: .utf8).trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return WanxiangStatus(version: version, bytes: installed ? size : (package?.modelBytes ?? 0),
                              installed: installed, enabled: enabled, packageVersion: package?.version)
    }
}
