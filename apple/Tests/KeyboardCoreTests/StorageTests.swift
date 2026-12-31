import Foundation
import Testing
@testable import KeyboardCore
#if os(macOS)
import Security
#endif

@Test func restrictedStorageIsPrivate() {
    #expect(KeyboardStorage.writableRoot(fullAccess: false) == KeyboardStorage.privateRoot)
}

#if os(macOS)
@Test func localMacPairSharesOneDomainPerChannelWithoutRedirectingSignedStorage() {
    let adHoc: [String: Any] = [kSecCodeInfoFlags as String: SecCodeSignatureFlags.adhoc.rawValue]
    var withTeam = adHoc
    withTeam[kSecCodeInfoTeamIdentifier as String] = "EXAMPLETEAM"
    for base in ["org.example.keyboard", "org.example.keyboard.beta"] {
        let group = "group." + base
        let app = base + ".mac"
        for bundle in [app, app + ".inputmethod.Fuyao"] {
            #expect(KeyboardStorage.localDomain(for: bundle, group: group, signing: adHoc) == app)
            for rights: [String: Any] in [["com.apple.security.app-sandbox": true],
                                          ["com.apple.security.application-groups": [group]]] {
                var signed = adHoc
                signed[kSecCodeInfoEntitlementsDict as String] = rights
                #expect(KeyboardStorage.localDomain(for: bundle, group: group, signing: signed) == nil)
            }
            #expect(KeyboardStorage.localDomain(for: bundle, group: group, signing: withTeam) == nil)
            #expect(KeyboardStorage.localDomain(for: bundle, group: group, signing: [:]) == nil)
            #expect(KeyboardStorage.localDomain(for: bundle, group: group, signing: [kSecCodeInfoFlags as String: UInt32(0)]) == nil)
            #expect(KeyboardStorage.localDomain(for: bundle, group: group + ".other", signing: adHoc) == nil)
        }
    }
    #expect(KeyboardStorage.localDomain(for: "../elsewhere.mac", group: "group.../elsewhere", signing: adHoc) == nil)
}
#endif

#if os(macOS)
@Test func loginKeychainStaysSilentAndRestoresTheCallersInteractionPolicy() throws {
    func interaction() -> Bool {
        var flag = DarwinBoolean(false)
        #expect(SecKeychainGetUserInteractionAllowed(&flag) == errSecSuccess)
        return flag.boolValue
    }

    // Exercise the real interaction switch without reading a user's keychain.
    let access = LoginKeychainAccess()
    let original = interaction()
    defer { SecKeychainSetUserInteractionAllowed(original) }
    let status = try access.perform(.personal) {
        #expect(!interaction())
        return errSecInteractionNotAllowed
    }
    #expect(status == errSecInteractionNotAllowed)
    #expect(interaction() == original)
    #expect(access.blocked(.personal))
    #expect(!access.blocked(.sync))
    for _ in 0..<100 {
        #expect(throws: TransferError.access) {
            try access.perform(.personal) {
                Issue.record("Repeated input must not query a blocked key")
                return errSecSuccess
            }
        }
    }
    let result = try access.perform(.personal, interactive: true) {
        #expect(interaction() == original)
        // A prompt must neither stall typing nor leak its permission to a concurrent read.
        #expect((try? access.perform(.sync) { errSecSuccess }) == nil)
        return errSecSuccess
    }
    #expect(result == errSecSuccess)
    #expect(!access.blocked(.personal))
    #expect(SecKeychainSetUserInteractionAllowed(false) == errSecSuccess)
    _ = try access.perform(.sync, interactive: true) {
        #expect(!interaction())
        return errSecUserCanceled
    }
    #expect(!interaction())
    #expect(access.blocked(.sync))
    #expect(!access.blocked(.personal))
}
#endif

@Test func missingKeyCannotReplaceAnExistingPersonalVault() throws {
    let vault = testVault()
    defer { try? FileManager.default.removeItem(at: vault.root) }
    try vault.locked {
        #expect(try vault.canCreateKey())
        try vault.save(["sample"], name: "vocabulary")
        #expect(try !vault.canCreateKey())
    }
}
