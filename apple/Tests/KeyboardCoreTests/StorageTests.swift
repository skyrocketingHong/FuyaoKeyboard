import Testing
@testable import KeyboardCore

@Test func restrictedStorageIsPrivate() {
    #expect(KeyboardStorage.writableRoot(fullAccess: false) == KeyboardStorage.privateRoot)
}
