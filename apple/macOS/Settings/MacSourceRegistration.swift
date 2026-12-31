// SPDX-License-Identifier: LGPL-2.1-or-later
import Carbon
import Foundation
import Security

struct MacSourceRegistration: Sendable {
    enum Status: Equatable {
        case checking, missing, mismatch, registered, enabling, enabled, unlisted, failed(OSStatus)
        case enableFailed(OSStatus), awaitingApproval, confirmMode, duplicate
    }

    let settings: Bundle

    private var sourceID: String? { settings.object(forInfoDictionaryKey: "FuyaoInputSourceID") as? String }
    private var methodID: String? { settings.object(forInfoDictionaryKey: "FuyaoInputMethodID") as? String }
    private var modeID: String? { settings.object(forInfoDictionaryKey: "FuyaoInputModeID") as? String }

    @MainActor private func sources(_ id: String, includingDisabled: Bool) -> [TISInputSource] {
        guard let methodID else { return [] }
        let kind = id == modeID ? kTISTypeKeyboardInputMode as String : kTISTypeKeyboardInputMethodModeEnabled as String
        let filter = [kTISPropertyInputSourceID as String: id,
                      kTISPropertyInputSourceType as String: kind,
                      kTISPropertyBundleID as String: methodID] as CFDictionary
        return TISCreateInputSourceList(filter, includingDisabled)?.takeRetainedValue() as? [TISInputSource] ?? []
    }

    @MainActor func currentStatus() -> Status {
        guard let sourceID, let modeID, methodID != nil else { return .mismatch }
        let methods = sources(sourceID, includingDisabled: false)
        let modes = sources(modeID, includingDisabled: false)
        let installedMethods = sources(sourceID, includingDisabled: true)
        guard methods.count <= 1, modes.count <= 1, installedMethods.count <= 1 else { return .duplicate }
        // With an enabled parent, enumerating disabled modes can make the default
        // mode appear enabled in this process before it is on the user's menu.
        if !methods.isEmpty, modes.isEmpty { return .registered }
        let installedModes = sources(modeID, includingDisabled: true)
        guard installedModes.count <= 1 else { return .duplicate }
        if !methods.isEmpty, !modes.isEmpty { return .enabled }
        if installedModes.isEmpty { return .missing }
        return installedMethods.isEmpty ? .unlisted : .registered
    }

    @MainActor func register(selected: URL?, enable: Bool = false) async -> Status {
        let state = currentStatus()
        guard state == .missing || (enable && state == .registered), let methodID else { return state }
        let beta = settings.bundleIdentifier?.hasSuffix(".beta.mac") == true
        let filename = beta ? "FuyaoInputMethod Beta.app" : "FuyaoInputMethod.app"
        let location = selected ?? URL(filePath: "/Library/Input Methods", directoryHint: .isDirectory)
            .appending(path: filename, directoryHint: .isDirectory)
        let scoped = selected?.startAccessingSecurityScopedResource() == true
        defer { if scoped { selected?.stopAccessingSecurityScopedResource() } }
        let url = location.resolvingSymlinksInPath()
        guard FileManager.default.fileExists(atPath: url.path) else { return .missing }
        guard await matchesInstalledPair(url, identifier: methodID) else { return .mismatch }
        guard !Task.isCancelled else { return .missing }
        // Another window or the system may have registered the source during verification.
        let verifiedState = currentStatus()
        guard verifiedState == .missing || (enable && verifiedState == .registered) else { return verifiedState }
        guard let sourceID, let modeID else { return .mismatch }
        let parentOnly = verifiedState == .registered && !sources(sourceID, includingDisabled: false).isEmpty
        let modes = sources(modeID, includingDisabled: true)
        guard modes.count <= 1 else { return .duplicate }
        if modes.isEmpty {
            let result = TISRegisterInputSource(url as CFURL)
            // A successful call can still produce no usable input source.
            let registered = currentStatus()
            if registered == .missing { return result == noErr ? .unlisted : .failed(result) }
            guard registered == .registered else { return registered }
        }
        // Only an explicit Add action reaches this point. Never switch the user's current source.
        guard enable else { return .registered }
        // TIS requires the parent to be enabled before the selectable mode.
        for id in [sourceID, modeID] {
            let enabled = sources(id, includingDisabled: false)
            guard enabled.count <= 1 else { return .duplicate }
            let cachedDefault = parentOnly && id == modeID && !enabled.isEmpty
            if !enabled.isEmpty && !cachedDefault { continue }
            let matches = sources(id, includingDisabled: true)
            guard matches.count <= 1 else { return .duplicate }
            guard let input = matches.first else { return .unlisted }
            let result = TISEnableInputSource(input)
            // The mode was already visible in this process before the request.
            // Wait for the system's change notification instead of trusting that same list.
            if cachedDefault { return result == noErr ? .confirmMode : .enableFailed(result) }
            if sources(id, includingDisabled: false).isEmpty {
                return result == noErr ? .awaitingApproval : .enableFailed(result)
            }
        }
        return currentStatus()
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
