// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

struct SyncObject: Sendable {
    let data: Data
    var tag: String?
}

private final class NoRedirects: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask,
                    willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest) async -> URLRequest? { nil }
}

/// The only mutable WebDAV object is fuyao-v1.index. Immutable data blocks use
/// create-only writes. Credentials must never be forwarded to another URL.
struct SyncDAV: Sendable {
    private let base: URL
    private let authorization: String
    private let session: URLSession

    init(directory: String, username: String, password: String, wifiOnly: Bool) throws {
        guard let url = URL(string: directory, encodingInvalidCharacters: false),
              let parts = URLComponents(url: url, resolvingAgainstBaseURL: false),
              parts.scheme?.lowercased() == "https", let host = parts.host, !host.isEmpty,
              parts.user == nil, parts.password == nil, parts.query == nil, parts.fragment == nil,
              (1...65535).contains(parts.port ?? 443), !parts.path.contains("%"), !parts.path.contains("\\"),
              parts.path.rangeOfCharacter(from: .controlCharacters) == nil,
              !parts.path.components(separatedBy: "/").contains(where: { $0 == "." || $0 == ".." }),
              parts.percentEncodedPath.components(separatedBy: "/").count == parts.path.components(separatedBy: "/").count,
              !username.contains(":"), username.contains(where: { !$0.isWhitespace }), !password.isEmpty,
              (username + password).rangeOfCharacter(from: .controlCharacters) == nil else { throw TransferError.invalid }
        base = url
        authorization = "Basic " + Data("\(username):\(password)".utf8).base64EncodedString()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpShouldSetCookies = false
        configuration.urlCredentialStorage = nil
        configuration.urlCache = nil
        configuration.timeoutIntervalForResource = 120
        configuration.allowsCellularAccess = !wifiOnly
        configuration.allowsExpensiveNetworkAccess = !wifiOnly
        session = URLSession(configuration: configuration)
    }

    static func isStrong(_ value: String) -> Bool {
        value.wholeMatch(of: /"[!#-~]*"/) != nil
    }

    private func request(_ name: String, method: String) throws -> URLRequest {
        guard name == SyncIndex.filename || name.wholeMatch(of: /fuyao-[a-f0-9]{64}\.bin/) != nil else {
            throw TransferError.invalid
        }
        var request = URLRequest(url: base.appending(path: name))
        request.httpMethod = method
        request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
        request.setValue(authorization, forHTTPHeaderField: "Authorization")
        return request
    }

    func read(_ name: String, limit: Int, head: Bool = false) async throws -> SyncObject? {
        let request = try request(name, method: head ? "HEAD" : "GET")
        let (bytes, response) = try await session.bytes(for: request, delegate: NoRedirects())
        defer { bytes.task.cancel() }
        guard let http = response as? HTTPURLResponse else { throw TransferError.access }
        if http.statusCode == 404 { return nil }
        guard http.statusCode == 200 else { throw TransferError.access }
        let length = http.expectedContentLength
        guard length <= limit else { throw TransferError.tooLarge }
        if head { return length == 0 ? nil : SyncObject(data: Data()) }
        var data = Data()
        for try await byte in bytes {
            guard data.count < limit else { throw TransferError.tooLarge }
            data.append(byte)
        }
        guard length < 0 || length == data.count else { throw TransferError.invalid }
        let tag = http.value(forHTTPHeaderField: "ETag")
        if name == SyncIndex.filename && !Self.isStrong(tag ?? "") { throw TransferError.conflict }
        return SyncObject(data: data, tag: tag)
    }

    func write(_ data: Data, name: String, tag: String?) async throws {
        var request = try request(name, method: "PUT")
        if let tag {
            guard name == SyncIndex.filename, Self.isStrong(tag) else { throw TransferError.conflict }
            request.setValue(tag, forHTTPHeaderField: "If-Match")
        } else {
            request.setValue("*", forHTTPHeaderField: "If-None-Match")
        }
        request.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
        request.httpBody = data
        let (bytes, response) = try await session.bytes(for: request, delegate: NoRedirects())
        defer { bytes.task.cancel() }
        guard let http = response as? HTTPURLResponse else { throw TransferError.access }
        if [409, 412, 428].contains(http.statusCode) { throw TransferError.conflict }
        guard (200...299).contains(http.statusCode) else { throw TransferError.access }
    }
}

enum SyncStorage: Sendable {
    case directory(URL)
    case dav(SyncDAV)

    private func path(_ name: String, in directory: URL) throws -> URL {
        guard BackupZIP.validSegment(name), name.hasPrefix("fuyao-") else { throw TransferError.invalid }
        let url = directory.appending(path: name)
        guard url.resolvingSymlinksInPath().path == directory.resolvingSymlinksInPath().appending(path: name).path
        else { throw TransferError.invalid }
        return url
    }

    func read(_ name: String, limit: Int, head: Bool = false) async throws -> SyncObject? {
        try Task.checkCancellation()
        switch self {
        case .dav(let dav): return try await dav.read(name, limit: limit, head: head)
        case .directory(let directory):
            let url = try path(name, in: directory)
            guard FileManager.default.fileExists(atPath: url.path) else { return nil }
            let attributes = try url.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey])
            guard attributes.isRegularFile == true, attributes.isSymbolicLink != true,
                  let size = attributes.fileSize, size > 0, size <= limit else { throw TransferError.invalid }
            if head { return SyncObject(data: Data()) }
            let file = try FileHandle(forReadingFrom: url)
            defer { try? file.close() }
            guard let data = try file.read(upToCount: size + 1), data.count == size else { throw TransferError.invalid }
            return SyncObject(data: data)
        }
    }

    func publish(_ data: Data, name: String, tag: String? = nil) async throws {
        try Task.checkCancellation()
        switch self {
        case .dav(let dav):
            try await dav.write(data, name: name, tag: tag)
        case .directory(let directory):
            let destination = try path(name, in: directory)
            let pending = directory.appending(path: ".fuyao-\(UUID().uuidString).part")
            try data.write(to: pending, options: .withoutOverwriting)
            defer { try? FileManager.default.removeItem(at: pending) }
            guard try Data(contentsOf: pending) == data else { throw TransferError.invalid }
            try Task.checkCancellation()
            try FileManager.default.moveItem(at: pending, to: destination)
        }
        guard try await read(name, limit: data.count)?.data == data else { throw TransferError.conflict }
    }
}
