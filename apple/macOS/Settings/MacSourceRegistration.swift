// SPDX-License-Identifier: LGPL-2.1-or-later
import Carbon
import Foundation
import Security

struct MacSourceRegistration: Sendable {
    enum Status: Equatable {
        case checking, missing, mismatch, registered, enabled, unlisted, failed(OSStatus)
    }

    let settings: Bundle

    private var sourceID: String? { settings.object(forInfoDictionaryKey: "FuyaoInputSourceID") as? String }
    private var methodID: String? { settings.object(forInfoDictionaryKey: "FuyaoInputMethodID") as? String }

    @MainActor func currentStatus() -> Status {
        guard let sourceID, let methodID else { return .mismatch }
        let filter = [kTISPropertyInputSourceID as String: sourceID,
                      kTISPropertyBundleID as String: methodID] as CFDictionary
        for all in [false, true] {
            if let list = TISCreateInputSourceList(filter, all)?.takeRetainedValue(), CFArrayGetCount(list) > 0 {
                return all ? .registered : .enabled
            }
        }
        return .missing
    }

    @MainActor func register(selected: URL?) async -> Status {
        let state = currentStatus()
        guard state == .missing, let methodID else { return state }
        let beta = settings.bundleIdentifier?.hasSuffix(".beta.mac") == true
        let filename = beta ? "FuyaoInputMethod Beta.app" : "FuyaoInputMethod.app"
        let url = selected ?? URL(filePath: "/Library/Input Methods", directoryHint: .isDirectory)
            .appending(path: filename, directoryHint: .isDirectory)
        let scoped = selected?.startAccessingSecurityScopedResource() == true
        defer { if scoped { selected?.stopAccessingSecurityScopedResource() } }
        guard FileManager.default.fileExists(atPath: url.path) else { return .missing }
        guard await matchesInstalledPair(url, identifier: methodID) else { return .mismatch }
        guard !Task.isCancelled else { return .missing }
        let result = TISRegisterInputSource(url as CFURL)
        // A successful call can still produce no usable input source.
        let registered = currentStatus()
        if registered != .missing { return registered }
        return result == noErr ? .unlisted : .failed(result)
    }

    // Only auto-register the matching signed companion in the package's system
    // location. A manual installation remains an explicit file-picker action.
    @concurrent private func matchesInstalledPair(_ url: URL, identifier: String) async -> Bool {
        guard let companion = Bundle(url: url), companion.bundleIdentifier == identifier,
              companion.object(forInfoDictionaryKey: "TISInputSourceID") as? String == sourceID,
              companion.object(forInfoDictionaryKey: "FuyaoSettingsID") as? String == settings.bundleIdentifier,
              let build = settings.object(forInfoDictionaryKey: "CFBundleVersion") as? String,
              companion.object(forInfoDictionaryKey: "CFBundleVersion") as? String == build else { return false }
        var app: SecStaticCode?
        var ime: SecStaticCode?
        var info: CFDictionary?
        guard SecStaticCodeCreateWithPath(settings.bundleURL as CFURL, [], &app) == errSecSuccess, let app,
              SecCodeCopySigningInformation(app, SecCSFlags(rawValue: kSecCSSigningInformation), &info) == errSecSuccess,
              let signing = info as? [String: Any],
              identifier.wholeMatch(of: /[A-Za-z0-9.-]+/) != nil,
              SecStaticCodeCreateWithPath(url as CFURL, [], &ime) == errSecSuccess, let ime else { return false }
        let rule: String
        if let team = signing[kSecCodeInfoTeamIdentifier as String] as? String {
            guard team.wholeMatch(of: /[A-Z0-9]{10}/) != nil else { return false }
            rule = "anchor apple generic and identifier \"\(identifier)\" and certificate leaf[subject.OU] = \"\(team)\""
        } else {
            // The local installer has no team. Only its exact input method,
            // pinned in the sealed settings app before signing, may register.
            guard let flags = signing[kSecCodeInfoFlags as String] as? UInt32,
                  SecCodeSignatureFlags(rawValue: flags).contains(.adhoc),
                  SecStaticCodeCheckValidity(app, [], nil) == errSecSuccess,
                  let hash = settings.object(forInfoDictionaryKey: "FuyaoLocalInputMethodCDHash") as? String,
                  hash.wholeMatch(of: /[0-9a-f]{40}/) != nil else { return false }
            rule = "identifier \"\(identifier)\" and cdhash H\"\(hash)\""
        }
        var requirement: SecRequirement?
        guard SecRequirementCreateWithString(rule as CFString, [], &requirement) == errSecSuccess, let requirement else {
            return false
        }
        return SecStaticCodeCheckValidity(ime, [], requirement) == errSecSuccess
    }
}
