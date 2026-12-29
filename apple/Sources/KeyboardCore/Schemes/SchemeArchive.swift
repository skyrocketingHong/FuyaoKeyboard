import Foundation
import ZIPFoundation

enum SchemeArchive {
    static let limit = 1 << 30
    static let instruction = "INCREMENTAL-README.txt"

    static func containsModel(_ url: URL) -> Bool {
        guard let archive = try? Archive(url: url, accessMode: .read, pathEncoding: nil) else { return false }
        return archive[KeyboardPackage.model] != nil && archive["default.yaml"] == nil
    }

    static func acceptsComponent(_ name: String) -> Bool {
        let lower = name.lowercased()
        return BackupZIP.validSegment(name) && !lower.hasPrefix(".") &&
            !["userdb", "sync", "installation.yaml", "user.yaml", "lua", "rime.lua", "fcitx5-themes"].contains(lower)
            && !lower.hasSuffix(".userdb") && !lower.hasSuffix(".userdb.txt")
    }

    static func allowed(_ path: String) -> Bool {
        let lower = path.lowercased()
        let parts = lower.components(separatedBy: "/")
        guard parts.allSatisfy(acceptsComponent) else { return false }
        if parts.first == "build" { return path == "build/zdict.reverse.bin" }
        if ["weasel.custom.yaml", "squirrel.custom.yaml", "fuyaorime-version.txt"].contains(lower) { return false }
        let dataSuffixes = [".yaml", ".txt", ".json", ".ocd2", ".gram", ".gram.version"]
        return lower == "license" || dataSuffixes.contains { lower.hasSuffix($0) }
    }

    static func deletions(_ readme: String, from base: String, to version: String) throws -> [String] {
        let lines = readme.split(omittingEmptySubsequences: false, whereSeparator: \.isNewline)
        let versions = lines.compactMap { $0.wholeMatch(of: /\s*适用版本\s*[:：]\s*(\S+)\s*->\s*(\S+)\s*/) }
        guard versions.count == 1, let match = versions.first, match.1 == base, match.2 == version else {
            throw SchemeError.incompatibleDelta
        }
        guard let header = lines.firstIndex(where: { $0.contains("已从配置包移除") }) else { return [] }
        var paths = [String]()
        for line in lines.dropFirst(header + 1) {
            guard line.hasPrefix("  - ") else { break }
            let path = String(line.dropFirst(4))
            guard path.components(separatedBy: "/").allSatisfy(BackupZIP.validSegment) else {
                throw SchemeError.invalidArchive
            }
            if allowed(path) { paths.append(path) }
        }
        return paths
    }

    @discardableResult
    static func extract(_ file: URL, to folder: URL, base: String?, version: String?,
                        modelOnly: Bool = false) throws -> KeyboardPackage? {
        do {
            return try unpack(file, to: folder, base: base, version: version, modelOnly: modelOnly)
        } catch {
            switch error {
            case TransferError.tooLarge: throw SchemeError.archiveTooLarge
            case is SchemeError, is CancellationError, is CocoaError, is POSIXError: throw error
            // Includes ZIPFoundation's private decompression errors.
            default: throw SchemeError.invalidArchive
            }
        }
    }

    private static func unpack(_ file: URL, to folder: URL, base: String?, version: String?,
                               modelOnly: Bool) throws -> KeyboardPackage? {
        let files = FileManager.default
        let archive: Archive
        let entries: [String: Entry]
        do {
            let values = try file.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey])
            guard values.isRegularFile == true, let size = values.fileSize else { throw SchemeError.unreadableArchive }
            guard size <= limit + (32 << 20) else { throw SchemeError.archiveTooLarge }
            archive = try Archive(url: file, accessMode: .read)
            entries = try BackupZIP.entries(archive, rime: true, bytesLimit: UInt64(limit), entryLimit: 20_000)
        } catch CocoaError.userCancelled {
            throw CancellationError()
        } catch is CocoaError, is POSIXError {
            throw SchemeError.unreadableArchive
        }
        var package: KeyboardPackage?
        if let marker = entries[KeyboardPackage.name] {
            let data = try BackupZIP.read(marker, in: archive, limit: 16 << 10)
            package = try KeyboardPackage.checked(data, version: version)
            guard entries.keys.allSatisfy({ !KeyboardPackage.modelFiles.contains($0.lowercased()) }) else {
                throw SchemeError.invalidArchive
            }
        }
        if modelOnly {
            guard Set(entries.keys) == KeyboardPackage.modelFiles else { throw SchemeError.invalidArchive }
        } else if let base, let version, let marker = entries[instruction] {
            let bytes = try BackupZIP.read(marker, in: archive, limit: 1 << 20)
            guard let text = String(data: bytes, encoding: .utf8) else { throw SchemeError.invalidArchive }
            for name in try deletions(text, from: base, to: version) {
                let destination = folder.appending(path: name)
                if files.fileExists(atPath: destination.path) {
                    guard try destination.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile == true else {
                        throw SchemeError.invalidArchive
                    }
                    try files.removeItem(at: destination)
                }
            }
        } else {
            guard base == nil, entries[instruction] == nil else { throw SchemeError.incompatibleDelta }
            guard entries["default.yaml"] != nil else { throw SchemeError.missingDefault }
        }
        for (name, entry) in entries where name != instruction && allowed(name) {
            try Task.checkCancellation()
            let destination = folder.appending(path: name)
            try files.createDirectory(at: destination.deletingLastPathComponent(), withIntermediateDirectories: true)
            if files.fileExists(atPath: destination.path) {
                guard try destination.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile == true else {
                    throw SchemeError.invalidArchive
                }
                try files.removeItem(at: destination)
            }
            try Data().write(to: destination, options: .withoutOverwriting)
            let stream = try FileHandle(forWritingTo: destination)
            defer { try? stream.close() }
            var remaining = entry.uncompressedSize
            let checksum = try archive.extract(entry, bufferSize: 65536) { chunk in
                try Task.checkCancellation()
                guard chunk.count <= remaining else { throw SchemeError.invalidArchive }
                try stream.write(contentsOf: chunk)
                remaining -= UInt64(chunk.count)
            }
            guard remaining == 0, checksum == entry.checksum else { throw SchemeError.invalidArchive }
        }
        return package
    }
}
