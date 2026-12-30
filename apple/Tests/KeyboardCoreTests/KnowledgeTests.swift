// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import Security
import Testing
@testable import KeyboardCore

private func append<T: FixedWidthInteger>(_ n: T, to data: inout Data) {
    withUnsafeBytes(of: n.littleEndian) { data.append(contentsOf: $0) }
}

func sampleLexicon(version: UInt32, word: String = "USB3.0接口", reading: String = "u s b 3 . 0 jie kou") -> Data {
    var data = Data("FYKNOW02".utf8)
    for n: UInt32 in [version, 1, 24, UInt32(48 + word.utf8.count + reading.utf8.count)] { append(n, to: &data) }
    append(UInt16(word.utf8.count), to: &data)
    append(UInt16(reading.utf8.count), to: &data)
    append(UInt32(1000), to: &data)
    data.append(contentsOf: [2, 1])
    append(UInt16(1000), to: &data)
    for n: UInt32 in [2, 5, 1] { append(n, to: &data) }
    data.append(contentsOf: word.utf8)
    data.append(contentsOf: reading.utf8)
    return data
}

@Test func knowledgeValidatesOffsetsTypesAndReadingAndDecaysOnlyTheTrend() throws {
    let binary = sampleLexicon(version: 1)
    let dictionary = try KnowledgeLexicon(bytes: binary)
    dictionary.visit(today: 19) { reading, frequency, start in
        #expect(dictionary.word(at: start) == "USB3.0接口")
        #expect(reading == "u s b 3 . 0 jie kou")
        #expect(frequency == 1125)
    }
    for position in [0, 11, 15, 16, 23, 25, 27, 31, 32, 33, 35, 39, 43, 48, binary.count - 1] {
        var invalid = binary
        invalid[position] = 255
        #expect(throws: ModelFailure.invalidPackage) { try KnowledgeLexicon(bytes: invalid) }
    }
    for reading in ["u s b 3 . 0 jie", "u s b 3 . 1 jie kou", "u s b 3 . 0 jie 演"] {
        #expect(throws: ModelFailure.invalidPackage) {
            try KnowledgeLexicon(bytes: sampleLexicon(version: 1, reading: reading))
        }
    }
}

@Test func knowledgeVerifiesPublisherIntegrityVersionAndRollback() throws {
    let root = URL.temporaryDirectory.appending(path: UUID().uuidString)
    try FileManager.default.createDirectory(at: root, withIntermediateDirectories: false)
    defer { try? FileManager.default.removeItem(at: root) }
    let attrs = [kSecAttrKeyType: kSecAttrKeyTypeRSA, kSecAttrKeySizeInBits: 2048] as CFDictionary
    let signer = try #require(SecKeyCreateRandomKey(attrs, nil))
    let publicKey = try #require(SecKeyCopyPublicKey(signer))
    let rsa = try #require(SecKeyCopyExternalRepresentation(publicKey, nil)) as Data
    // X.509 SubjectPublicKeyInfo as exported by the offline resource builder.
    let spki = Data([0x30,0x82,0x01,0x22,0x30,0x0d,0x06,0x09,0x2a,0x86,0x48,0x86,
                     0xf7,0x0d,0x01,0x01,0x01,0x05,0x00,0x03,0x82,0x01,0x0f,0x00]) + rsa
    func pack(_ version: UInt32, corrupt: Bool = false) throws -> URL {
        var data = sampleLexicon(version: version)
        let metadata: [String: Any] = ["format": 2, "version": version, "bytes": data.count,
                                      "sha256": data.transferDigest, "entries": 1, "language": "zh-Hans"]
        let json = try JSONSerialization.data(withJSONObject: metadata)
        let signature = try #require(SecKeyCreateSignature(signer, .rsaSignatureMessagePKCS1v15SHA256,
                                                           json as CFData, nil)) as Data
        if corrupt { data[31] ^= 1 }
        let file = root.appending(path: UUID().uuidString + ".zip")
        try BackupZIP.write(["manifest.json": json, "manifest.sig": signature, "lexicon.bin": data,
                             "publisher.der": spki]).write(to: file)
        return file
    }
    let release = KnowledgeStore(root: root)
    let store = KnowledgeStore(root: root, trusted: spki.transferDigest)
    let first = try pack(1)
    #expect(throws: ModelFailure.invalidPackage) { try release.install(first) }
    try store.install(first)
    let id = try #require(store.current)
    #expect(try store.load(id).version == 1)
    #expect(throws: ModelFailure.invalidPackage) { try store.install(pack(2, corrupt: true)) }
    #expect(store.current == id && !store.canRollBack)
    try store.install(pack(2))
    #expect(store.version == 2 && store.canRollBack)
    try store.rollBack()
    #expect(store.current == id && store.version == 1)
    #expect(throws: ModelFailure.invalidPackage) { try store.install(pack(2)) }
    try store.rollBack()
    #expect(store.version == 2)
}
