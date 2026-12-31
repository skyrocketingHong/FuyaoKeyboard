// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import Security
#if os(macOS)
import Synchronization
#endif

/// Only the installation key is shared with the keyboard. Transfer credentials
/// use the managing app's own Keychain group and never enter shared defaults.
public enum DeviceKeychain: Sendable {
    case personal, sync

    private func query() throws -> [String: Any] {
        let field = self == .personal ? "FuyaoKeychainGroup" : "FuyaoTransferKeychainGroup"
        guard let group = Bundle.main.object(forInfoDictionaryKey: field) as? String,
              !group.isEmpty else { throw TransferError.access }
        let service = self == .personal ? "FuyaoKeyboard.personal.v1" : "FuyaoKeyboard.sync.v1"
        let account = self == .personal ? "key" : "plan"
        #if os(macOS)
        // A verified local ad-hoc pair has neither an app group nor keychain
        // entitlements. The login keychain still enforces its normal ACL.
        if let domain = KeyboardStorage.localDomain {
            return [kSecClass as String: kSecClassGenericPassword,
                    kSecAttrService as String: domain + "." + service,
                    kSecAttrAccount as String: account]
        }
        #endif
        return [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service,
                kSecAttrAccount as String: account, kSecUseDataProtectionKeychain as String: true,
                kSecAttrAccessGroup as String: group]
    }

    private func perform(interactive: Bool = false, _ operation: () -> OSStatus) throws -> OSStatus {
        #if os(macOS)
        if KeyboardStorage.localDomain != nil {
            return try Self.login.perform(self, interactive: interactive, operation)
        }
        #endif
        return operation()
    }

    func read(interactive: Bool = false) throws -> Data? {
        var params = try query()
        params[kSecReturnData as String] = true
        var result: CFTypeRef?
        let status = try perform(interactive: interactive) { SecItemCopyMatching(params as CFDictionary, &result) }
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let data = result as? Data else { throw TransferError.access }
        return data
    }

    func save(_ data: Data) throws {
        let identity = try query()
        var params = identity
        if params[kSecUseDataProtectionKeychain as String] != nil {
            params[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        }
        params[kSecValueData as String] = data
        let status = try perform {
            let added = SecItemAdd(params as CFDictionary, nil)
            guard added == errSecDuplicateItem else { return added }
            // Never replace a personal key created concurrently by the other process.
            guard self == .sync else { return errSecSuccess }
            let change = [kSecValueData as String: data]
            return SecItemUpdate(identity as CFDictionary, change as CFDictionary)
        }
        guard status == errSecSuccess else { throw TransferError.access }
    }

    func remove() throws {
        guard self == .sync else { throw TransferError.access }
        let identity = try query()
        let status = try perform { SecItemDelete(identity as CFDictionary) }
        guard status == errSecSuccess || status == errSecItemNotFound else { throw TransferError.access }
    }

    #if os(macOS)
    private static let login = LoginKeychainAccess()

    public var needsAuthorization: Bool { Self.login.blocked(self) }

    /// Only a deliberate menu or button action may request UI. Verify that
    /// subsequent unattended reads actually work, without retaining the secret.
    public func authorize() async throws {
        guard KeyboardStorage.localDomain != nil, needsAuthorization else { return }
        try await Task.detached(priority: .userInitiated) {
            guard let data = try read(interactive: true), try read() == data else { throw TransferError.access }
        }.value
    }
    #endif
}

#if os(macOS)
/// LAContext only controls the data protection keychain. The file-based
/// login keychain uses a process-wide switch. Serialize the short changes
/// and never let typing wait behind a user-initiated password dialog.
final class LoginKeychainAccess: Sendable {
    private let gate = NSLock()
    private let retryAfter = Mutex<[DeviceKeychain: ContinuousClock.Instant]>([:])

    func blocked(_ item: DeviceKeychain) -> Bool {
        retryAfter.withLock { $0[item] != nil }
    }

    func perform(_ item: DeviceKeychain, interactive: Bool = false, _ operation: () -> OSStatus) throws -> OSStatus {
        guard gate.try() else { throw TransferError.conflict }
        defer { gate.unlock() }
        if !interactive, let retry = retryAfter.withLock({ $0[item] }), retry > .now {
            throw TransferError.access
        }
        var allowed = DarwinBoolean(false)
        guard SecKeychainGetUserInteractionAllowed(&allowed) == errSecSuccess else { throw TransferError.access }
        let suppress = allowed.boolValue && !interactive
        if suppress, SecKeychainSetUserInteractionAllowed(false) != errSecSuccess { throw TransferError.access }
        defer { if suppress { SecKeychainSetUserInteractionAllowed(true) } }

        let status = operation()
        retryAfter.withLock { attempts in
            switch status {
            case errSecInteractionNotAllowed, errSecAuthFailed, errSecUserCanceled, errSecInteractionRequired:
                attempts[item] = .now + .seconds(30)
            case errSecSuccess, errSecItemNotFound:
                attempts[item] = nil
            default: break
            }
        }
        return status
    }
}
#endif
