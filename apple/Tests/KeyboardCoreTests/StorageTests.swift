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
