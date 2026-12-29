// SPDX-License-Identifier: LGPL-2.1-or-later
import Darwin
import Foundation

extension SchemeArchive {
    /// Traverse only the user-selected directory. Use descriptors throughout so
    /// an entry changing to a symlink cannot redirect a read outside the grant.
    static func copyFolder(_ source: URL, to target: URL) throws -> KeyboardPackage? {
        guard source.isFileURL, acceptsComponent(source.lastPathComponent),
              try source.resourceValues(forKeys: [.isSymbolicLinkKey]).isSymbolicLink != true else {
            throw SchemeError.invalidFolder
        }
        let origin = source.resolvingSymlinksInPath().standardizedFileURL.pathComponents
        let store = target.deletingLastPathComponent().resolvingSymlinksInPath().standardizedFileURL.pathComponents
        guard !store.starts(with: origin), !origin.starts(with: store) else { throw SchemeError.invalidFolder }
        let descriptor = open(source.path, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC)
        guard descriptor >= 0 else { throw SchemeError.invalidFolder }
        defer { close(descriptor) }
        var walker = FolderReader(destination: target)
        try walker.copyDirectory(descriptor, components: [])
        guard walker.hasDefault else { throw SchemeError.missingDefault }
        let package = try KeyboardPackage.read(in: target, version: nil)
        if let package, walker.modelFilesPresent {
            let gram = target.appending(path: KeyboardPackage.model)
            let label = target.appending(path: KeyboardPackage.label)
            guard FileManager.default.fileExists(atPath: gram.path),
                  FileManager.default.fileExists(atPath: label.path),
                  try label.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? Int.max <= 256,
                  try String(contentsOf: label, encoding: .utf8).trimmingCharacters(in: .whitespacesAndNewlines) == package.modelVersion,
                  try package.modelBytes == nil || (gram.resourceValues(forKeys: [.fileSizeKey]).fileSize == package.modelBytes),
                  try KeyboardPackage.digest(gram) == package.modelSha256 else { throw SchemeError.invalidArchive }
        }
        return package
    }

    private struct FolderReader {
        let destination: URL
        var hasDefault = false
        var modelFilesPresent = false
        var count = 0
        var remaining = limit

        mutating func copyDirectory(_ descriptor: Int32, components: [String]) throws {
            let copy = dup(descriptor)
            guard copy >= 0 else { throw SchemeError.invalidFolder }
            guard let directory = fdopendir(copy) else {
                close(copy)
                throw SchemeError.invalidFolder
            }
            defer { closedir(directory) }
            var names = Set<String>()
            while true {
                try Task.checkCancellation()
                errno = 0
                guard let entry = readdir(directory) else {
                    if errno != 0 { throw SchemeError.invalidFolder }
                    return
                }
                let name = withUnsafeBytes(of: entry.pointee.d_name) { raw in
                    String(bytes: raw.prefix(Int(entry.pointee.d_namlen)), encoding: .utf8)
                }
                guard let name else { throw SchemeError.invalidFolder }
                if name == "." || name == ".." { continue }
                count += 1
                guard count <= 20_000, components.count < 128 else { throw SchemeError.archiveTooLarge }
                guard BackupZIP.validSegment(name), names.insert(name.lowercased()).inserted else {
                    throw SchemeError.invalidFolder
                }
                guard acceptsComponent(name) else { continue }
                let parts = components + [name]
                let path = parts.joined(separator: "/")
                guard path.utf8.count <= 4096 else { throw SchemeError.invalidFolder }
                guard path.lowercased() != instruction.lowercased() else { throw SchemeError.incompatibleDelta }
                if parts.first?.lowercased() == "build", path != "build", path != "build/zdict.reverse.bin" { continue }
                var info = stat()
                guard fstatat(descriptor, name, &info, AT_SYMLINK_NOFOLLOW) == 0 else { throw SchemeError.invalidFolder }
                let kind = info.st_mode & S_IFMT
                guard kind == S_IFDIR || kind == S_IFREG else { throw SchemeError.invalidFolder }
                guard kind == S_IFDIR || allowed(path) else { continue }
                let flags = O_RDONLY | O_NOFOLLOW | O_CLOEXEC | O_NONBLOCK | (kind == S_IFDIR ? O_DIRECTORY : 0)
                let file = openat(descriptor, name, flags)
                guard file >= 0 else { throw SchemeError.invalidFolder }
                defer { close(file) }
                var opened = stat()
                guard fstat(file, &opened) == 0, opened.st_dev == info.st_dev, opened.st_ino == info.st_ino,
                      opened.st_mode & S_IFMT == kind else { throw SchemeError.invalidFolder }
                if kind == S_IFDIR {
                    try copyDirectory(file, components: parts)
                } else {
                    guard opened.st_nlink == 1 else { throw SchemeError.invalidFolder }
                    guard opened.st_size >= 0, opened.st_size <= remaining else { throw SchemeError.archiveTooLarge }
                    remaining -= Int(opened.st_size)
                    try copyFile(file, size: Int(opened.st_size), to: destination.appending(path: path))
                    if path == "default.yaml" { hasDefault = true }
                    if KeyboardPackage.modelFiles.contains(path.lowercased()) { modelFilesPresent = true }
                }
            }
        }

        private func copyFile(_ descriptor: Int32, size: Int, to output: URL) throws {
            try FileManager.default.createDirectory(at: output.deletingLastPathComponent(), withIntermediateDirectories: true)
            try Data().write(to: output, options: .withoutOverwriting)
            let input = FileHandle(fileDescriptor: descriptor, closeOnDealloc: false)
            let writer = try FileHandle(forWritingTo: output)
            defer { try? writer.close() }
            var bytes = size
            while let chunk = try input.read(upToCount: min(65536, bytes + 1)) {
                try Task.checkCancellation()
                guard !chunk.isEmpty, chunk.count <= bytes else { throw SchemeError.invalidFolder }
                try writer.write(contentsOf: chunk)
                bytes -= chunk.count
            }
            guard bytes == 0 else { throw SchemeError.invalidFolder }
        }
    }
}
