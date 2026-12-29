// SPDX-License-Identifier: LGPL-2.1-or-later
import CommonCrypto
import CryptoKit
import Foundation
import Security

/// Wire-compatible with Android BackupProtection v1. Length, ordinal and
/// purpose are authenticated on every record, including the final short one.
struct BackupCipher: Sendable {
    static let magic = Data("FUYAOKB1".utf8)
    static let product = "FuyaoKeyboard/user-data/v1"
    private static let block = 1 << 20
    let password: String

    static func valid(_ password: String) -> Bool {
        (12...256).contains(password.utf16.count) && password.contains { !$0.isWhitespace }
    }

    private func key(salt: Data) throws -> SymmetricKey {
        guard Self.valid(password) else { throw TransferError.password }
        var bytes = [UInt8](repeating: 0, count: 32)
        defer { bytes.withUnsafeMutableBytes { _ = memset_s($0.baseAddress, $0.count, 0, $0.count) } }
        let status = password.withCString { ptr in
            salt.withUnsafeBytes { raw in
                CCKeyDerivationPBKDF(CCPBKDFAlgorithm(kCCPBKDF2), ptr, password.utf8.count,
                    raw.bindMemory(to: UInt8.self).baseAddress, salt.count, CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256),
                    600_000, &bytes, 32)
            }
        }
        guard status == kCCSuccess else { throw TransferError.access }
        return SymmetricKey(data: bytes)
    }

    private func bigEndian(_ value: Int) -> Data { withUnsafeBytes(of: UInt32(value).bigEndian) { Data($0) } }

    func seal(_ data: Data, purpose: String) throws -> Data {
        guard !data.isEmpty, data.count <= 256 << 20 else { throw TransferError.tooLarge }
        var random = [UInt8](repeating: 0, count: 24)
        guard SecRandomCopyBytes(kSecRandomDefault, 24, &random) == errSecSuccess else { throw TransferError.access }
        let key = try key(salt: Data(random.prefix(16)))
        let size = bigEndian(data.count)
        var output = size + random
        for offset in stride(from: 0, to: data.count, by: Self.block) {
            try Task.checkCancellation()
            let index = bigEndian(offset / Self.block)
            let iv = try AES.GCM.Nonce(data: Data(random.suffix(8)) + index)
            let bytes = data.dropFirst(offset).prefix(Self.block)
            let sealed = try AES.GCM.seal(bytes, using: key, nonce: iv, authenticating: Data(purpose.utf8) + size + index)
            output.append(sealed.ciphertext)
            output.append(sealed.tag)
        }
        return output
    }

    func open(_ data: Data, purpose: String, limit: Int = 128 << 20) throws -> Data {
        var remaining = data
        var result = Data()
        try decode(size: data.count, purpose: purpose, limit: limit, read: { count in
            defer { remaining = remaining.dropFirst(count) }
            return Data(remaining.prefix(count))
        }) { result.append($0) }
        return result
    }

    // A full Android backup may include several GiB of platform-only models.
    // Authenticate it in a protected staging directory without loading it into RAM.
    func openArchive(_ input: URL, into output: URL) throws {
        let source = try FileHandle(forReadingFrom: input)
        defer { try? source.close() }
        let length = try source.seekToEnd()
        guard length <= 0xffff_fffe else { throw TransferError.tooLarge }
        try source.seek(toOffset: 0)
        guard try source.read(upToCount: Self.magic.count) == Self.magic else { throw TransferError.invalid }
        try Data().write(to: output, options: .withoutOverwriting)
        let target = try FileHandle(forWritingTo: output)
        defer { try? target.close() }
        try decode(size: Int(length) - Self.magic.count, purpose: Self.product, limit: 0xffff_fffe, read: {
            try source.read(upToCount: $0) ?? Data()
        }, write: { try target.write(contentsOf: $0) })
        guard try source.read(upToCount: 1)?.isEmpty != false else { throw TransferError.invalid }
        try target.synchronize()
    }

    private func decode(size: Int, purpose: String, limit: Int, read: (Int) throws -> Data,
                        write: (Data) throws -> Void) throws {
        let header = try read(28)
        guard header.count == 28 else { throw TransferError.invalid }
        let bytes = header.prefix(4)
        let length = bytes.reduce(0) { ($0 << 8) | Int($1) }
        guard length > 0, length <= limit, size == 28 + length + ((length + Self.block - 1) / Self.block) * 16
        else { throw TransferError.invalid }
        let key = try key(salt: header.subdata(in: 4..<20))
        for offset in stride(from: 0, to: length, by: Self.block) {
            try Task.checkCancellation()
            let index = bigEndian(offset / Self.block)
            let iv = try AES.GCM.Nonce(data: Data(header.suffix(8)) + index)
            let count = min(length - offset, Self.block)
            let block = try read(count + 16)
            guard block.count == count + 16 else { throw TransferError.invalid }
            let box = try AES.GCM.SealedBox(nonce: iv, ciphertext: block.prefix(count), tag: block.suffix(16))
            let plain: Data
            do { plain = try AES.GCM.open(box, using: key, authenticating: Data(purpose.utf8) + bytes + index) }
            catch { throw TransferError.password }
            try write(plain)
        }
    }
}
