// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import Testing
@testable import KeyboardCore

private let testPassword = "测试-passphrase-01"
private let sample = Data("#@/db_name\tdemo\n#@/db_type\tuserdb\n测试\tce shi\tc=1\n".utf8)

@Test func androidArchiveFixtures() throws {
    // Synthetic fixtures generated on the JVM by PortableArchive.write and BackupProtection.write.
    let fkb = """
    RlVZQU9LQjEAAAKt7gN6NQqoukj1JPFAiI1Q59EAe8oGV6RxK1CMM7C5LIPf9YeqPARQlWrErH7M7pkwnrK8iXd2XARhwbBM
    fqDiCa4WXSLQgcvC/q7Fx8p0pu2wAhrLVa+ES+VRQhRCOPipWNpk3z/LL13sEq5XSLKz7+7Z8Qk9WdM0Qsx4GGvnuyzIF+a1
    xbUC9+yAAHkaWWLNu/1Z+mKG5op0CkhnW9/D624m9vRReQ/KKdumQMWHR0DZMdO92BqD+g/Dg74MUpEOO60febikxdl3wKWz
    NmKt0bRsM57Jxn20fZLgh8RE6V2nNqm+bOEXhzRi6GwRNV9yUbL8rSUzInYaivuQ96IoYbXvb3slzqM47QKkHlU+eA9bAFkr
    RKHOdP+B3XzEnDj3+40b3FXslwn5MwXaHpVRepa2HREZAXUxj/6jJDp6szfSt5VAMfnzzeTeU8aDyKtQ5rtN86J/UIDuTdgK
    B5tErXw+DmEm5MT+rKOc9CYFHO+6nb6a02vkbvrCbPq8FFiW835nayog/Wl1ahoJzY6fQUKf9DQy5RasxfT3DVSPWnJkslD/
    G8GOmIZ9UX79tzHKjAJsfjMq0q/Z4zPCPV2xybnnPZlE5c4509FprLN7x10SCS+W/5pQFugWyEXhzG0/78JLDmpDQyvG6uMM
    lVmaboi4AUgEOSnMoNQN+FzjJKTTwxcvun1C6VpGVnCYgQcgVARBqX37KAnjpVFVxC5U3+wtF+MRk3PlDsReEFLuDMAt4Cn5
    1zxBnSxI1oY9uhU30Zo8dq98KdRenvNQElKLGqvdKyRHkNNqmUEmhnF9oL5e+5rO1RZwfWzT0Aa7nh28ZR0QWJH1OZrLP7o/
    IgNJhv4YpLWUM+uKblI8UpoaM+vWypq2uKzwH6GkFRLxAHF3FGd0pWV+pxGWMslh/ncWHTOfH+FXRewJ5QeLAdw+0TkyiPvh
    ZnwbWmovh1MzwiSemHlNYzE=
    """
    let wrapped = """
    UEsDBBQACAgIACBSnV0AAAAAAAAAAAAAAAAWAAAAa2V5Ym9hcmQtYmFja3VwLXYxLmJpbgH/AAD/AAAA01btu8G2o5jjsBuZ
    61nAa0pZQbusTmQuf0qmfqk5RNmu/Mcmvyf0PZQ1OrXFjf7v4nuISnlYTJchOm/JnC0Ur8VBjenU7t8QhgAwhAH5yHZjArok
    c7wXtP7hBw8Bk1Khg133Q33eyw47vxxNsXN1WKJrP+FYzWXiqUAkyU4ZkhMS06KCxV4ni7SHTVVZWCsji/WUi+WZ+4eaHoEX
    Csn8YF3JPTFj6Dq3TnOGm+Fa3YXrM39jgSlCvdSmrgnDIIlatiNMFFC4YOuZNznElEawP5oKOTBRsVJzwLJh/IB2LEKjBsuY
    yARyG+snzpkTLLa0piw7jmFd3cVEWA1wUEsHCFKPOPgEAQAA/wAAAFBLAQIUABQACAgIACBSnV1Sjzj4BAEAAP8AAAAWAAAA
    AAAAAAAAAAAAAAAAAABrZXlib2FyZC1iYWNrdXAtdjEuYmluUEsFBgAAAAABAAEARAAAAEgBAAAAAA==
    """
    let vault = testVault()
    defer { try? FileManager.default.removeItem(at: vault.root) }
    try FileManager.default.createDirectory(at: vault.root, withIntermediateDirectories: true)
    let reader = KeyboardArchive(vault: vault, password: testPassword)
    let file = vault.root.appending(path: "android.fkb")
    try #require(Data(base64Encoded: fkb, options: .ignoreUnknownCharacters)).write(to: file)
    let review = try reader.inspect(file)
    #expect(review.phrases.map(\.text) == ["测试常用语"])
    #expect(review.snapshots.files.values.first == sample)
    try review.restore([.phrases, .dictionaries], vault: vault)
    try review.restore([.phrases], vault: vault)
    #expect(try ClipStore(vault: vault).entries(phrases: true).count == 1)
    let other = vault.root.appending(path: "android.fuyaokeyboardbackup")
    try #require(Data(base64Encoded: wrapped, options: .ignoreUnknownCharacters)).write(to: other)
    #expect(try reader.inspect(other).snapshots.files["android/demo.userdb.txt"] == sample)
}

@Test func selectiveRestore() throws {
    let from = testVault()
    let to = testVault()
    defer {
        try? FileManager.default.removeItem(at: from.root)
        try? FileManager.default.removeItem(at: to.root)
    }
    try ClipStore(vault: from).add("masked", sensitive: true)
    try ClipStore(vault: to).add("retain")
    try PersonalLexicon(vault: from).learn("示例", code: "sl")
    let data = try KeyboardArchive(vault: from, password: testPassword).export([.clipboard, .learning, .vocabulary])
    let file = from.root.appending(path: "transfer.fkb")
    try data.write(to: file)
    let reader = KeyboardArchive(vault: to, password: testPassword)
    let review = try reader.inspect(file)
    #expect(review.history.first?.sensitive == true)
    try review.restore([.learning, .vocabulary], vault: to)
    #expect(try PersonalLexicon(vault: to).matches(code: "sl", context: "") == ["示例"])
    #expect(try ClipStore(vault: to).entries().first?.text == "retain")
    try ClipStore(vault: to).add("after preview")
    #expect(throws: TransferError.conflict) { try review.restore([.clipboard], vault: to) }
    #expect(try ClipStore(vault: to).entries().first?.text == "after preview")
    try reader.inspect(file).restore([.clipboard], vault: to)
    #expect(try ClipStore(vault: to).entries().first?.sensitive == true)
    try data.dropLast().write(to: file)
    #expect(throws: TransferError.invalid) { _ = try reader.inspect(file) }
}

@Test func authenticatedRecordsAndRimeValidation() throws {
    let cipher = BackupCipher(password: testPassword)
    let input = Data(repeating: 0x31, count: (1 << 20) + 5)
    var data = try cipher.seal(input, purpose: "Learning")
    #expect(try cipher.open(data, purpose: "Learning") == input)
    #expect(throws: TransferError.password) { _ = try cipher.open(data, purpose: "Vocabulary") }
    data[data.count - 1] ^= 1
    #expect(throws: TransferError.password) { _ = try cipher.open(data, purpose: "Learning") }
    #expect(throws: TransferError.invalid) { _ = try RimeSnapshots.validate(sample, name: "other.userdb.txt") }
    let zip = try BackupZIP.write(["../demo.userdb.txt": sample])
    #expect(throws: TransferError.invalid) { _ = try RimeSnapshots.inspect(zip, cipher: cipher) }
}


@Test func restoringSnapshotsRejectsSymlinkAncestors() throws {
    let vault = testVault()
    let outside = URL.temporaryDirectory.appending(path: UUID().uuidString)
    defer {
        try? FileManager.default.removeItem(at: vault.root)
        try? FileManager.default.removeItem(at: outside)
    }
    try FileManager.default.createDirectory(at: outside, withIntermediateDirectories: false)
    try FileManager.default.createDirectory(at: vault.root, withIntermediateDirectories: false)
    try FileManager.default.createSymbolicLink(at: vault.root.appending(path: "RimeUser"), withDestinationURL: outside)
    let files = try RimeSnapshots(files: ["sample/demo.userdb.txt": sample]).staged()
    #expect(throws: TransferError.invalid) { try vault.locked { try vault.replace(files) } }
    #expect(try FileManager.default.contentsOfDirectory(atPath: outside.path).isEmpty)
}

@Test func incompleteDirectoryDoesNotAcceptPrefix() throws {
    var zip = try BackupZIP.write(["a/demo.userdb.txt": sample, "z/readme.txt": Data("test".utf8)])
    let marker = Data([0x50, 0x4b, 0x01, 0x02])
    let last = try #require(zip.range(of: marker, options: .backwards))
    // An unsupported final entry makes the ZIP iterator stop after the valid snapshot.
    zip[last.lowerBound + 8] |= 1
    let cipher = BackupCipher(password: testPassword)
    #expect(throws: TransferError.invalid) { _ = try RimeSnapshots.inspect(zip, cipher: cipher) }
}
