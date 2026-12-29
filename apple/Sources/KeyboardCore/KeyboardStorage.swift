import Foundation
#if os(macOS)
import Security
#endif

public enum KeyboardStorage {
    static var group: String? {
        Bundle.main.object(forInfoDictionaryKey: "FuyaoAppGroup") as? String
    }

    #if os(macOS)
    // macOS returns a group URL even without an entitlement. Only the local
    // ad-hoc pair shares Application Support. A provisioned app must never
    // switch stores on a transient filesystem error.
    private static let localDomain: String? = {
        var process: SecCode?
        var code: SecStaticCode?
        var info: CFDictionary?
        guard SecCodeCopySelf([], &process) == errSecSuccess, let process,
              SecCodeCopyStaticCode(process, [], &code) == errSecSuccess, let code,
              SecCodeCopySigningInformation(code, SecCSFlags(rawValue: kSecCSSigningInformation), &info) == errSecSuccess,
              let signing = info as? [String: Any] else { return nil }
        return localDomain(for: Bundle.main.bundleIdentifier, group: group, signing: signing)
    }()

    static func localDomain(for bundleID: String?, group: String?, signing: [String: Any]) -> String? {
        guard let flags = signing[kSecCodeInfoFlags as String] as? UInt32,
              SecCodeSignatureFlags(rawValue: flags).contains(.adhoc),
              signing[kSecCodeInfoTeamIdentifier as String] == nil,
              let group, group.hasPrefix("group.") else { return nil }
        let rights = signing[kSecCodeInfoEntitlementsDict as String] as? [String: Any]
        guard rights?["com.apple.security.app-sandbox"] as? Bool != true,
              rights?["com.apple.security.application-groups"] == nil else { return nil }
        let base = String(group.dropFirst("group.".count))
        guard base.wholeMatch(of: /[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+/) != nil else { return nil }
        let domain = base + ".mac"
        guard bundleID == domain || bundleID == domain + ".inputmethod.Fuyao" else { return nil }
        return domain
    }
    #endif

    public static var defaults: UserDefaults {
        #if os(macOS)
        if let localDomain { return UserDefaults(suiteName: localDomain + ".local") ?? .standard }
        #endif
        return group.flatMap(UserDefaults.init(suiteName:)) ?? .standard
    }

    public static var sharedRoot: URL {
        #if os(macOS)
        if let localDomain {
            return URL.applicationSupportDirectory.appending(path: localDomain, directoryHint: .isDirectory)
                .appending(path: "Keyboard", directoryHint: .isDirectory)
        }
        #endif
        return group.flatMap { FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: $0) }?
            .appending(path: "Keyboard", directoryHint: .isDirectory) ?? privateRoot
    }

    static var privateRoot: URL {
        URL.applicationSupportDirectory.appending(path: "Keyboard", directoryHint: .isDirectory)
    }

    public static func writableRoot(fullAccess: Bool) -> URL {
        fullAccess ? sharedRoot : privateRoot
    }
}
