// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation

/// Applies to the interface only. Rime schemas, input languages and system preferences are independent.
public enum InterfaceLanguage: String, CaseIterable, Sendable {
    case system
    case simplifiedChinese = "zh-Hans"
    case english = "en"

    public static let key = "interfaceLanguage"
    @MainActor public static let preferences = KeyboardStorage.defaults

    @MainActor public static var current: Self {
        preferences.string(forKey: key).flatMap(Self.init(rawValue:)) ?? .system
    }

    public func locale(following system: Locale) -> Locale {
        self == .system ? system : Locale(identifier: rawValue)
    }

    public func resolve(_ resource: LocalizedStringResource) -> String {
        var localized = resource
        localized.locale = locale(following: resource.locale)
        return String(localized: localized)
    }
}

/// UIKit and AppKit do not inherit the SwiftUI environment's locale.
@MainActor public func keyboardString(_ resource: LocalizedStringResource) -> String {
    InterfaceLanguage.current.resolve(resource)
}
