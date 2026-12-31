// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import Carbon
import KeyboardCore

/// Enumerate only enabled selectable layouts and modes. The input method
/// parent is not a second entry for a language.
@MainActor
struct MacInputSource: Identifiable {
    let id: String
    let name: String
    let language: String
    private let source: TISInputSource

    private static func value(_ source: TISInputSource, _ key: CFString) -> AnyObject? {
        guard let raw = TISGetInputSourceProperty(source, key) else { return nil }
        return Unmanaged<AnyObject>.fromOpaque(raw).takeUnretainedValue()
    }

    private init?(_ source: TISInputSource) {
        guard let id = Self.value(source, kTISPropertyInputSourceID) as? String, !id.isEmpty,
              Self.value(source, kTISPropertyInputSourceCategory) as? String == kTISCategoryKeyboardInputSource as String,
              Self.value(source, kTISPropertyInputSourceIsSelectCapable) as? Bool == true,
              Self.value(source, kTISPropertyInputSourceIsEnabled) as? Bool == true else { return nil }
        self.source = source
        self.id = id
        name = Self.value(source, kTISPropertyLocalizedName) as? String ?? id
        language = (Self.value(source, kTISPropertyInputSourceLanguages) as? [String])?.first ?? ""
    }

    static var current: Self? {
        guard let source = TISCopyCurrentKeyboardInputSource()?.takeRetainedValue() else { return nil }
        return Self(source)
    }

    static var available: [Self] {
        let filter = [kTISPropertyInputSourceCategory as String: kTISCategoryKeyboardInputSource as String]
        let items = TISCreateInputSourceList(filter as CFDictionary, false)?.takeRetainedValue() as? [TISInputSource] ?? []
        let choices = items.compactMap { Self($0) }
        let byID = Dictionary(grouping: choices, by: \.id)
        return choices.filter { byID[$0.id]?.count == 1 }
    }

    func select() -> Bool {
        TISSelectInputSource(source) == noErr
    }

    var isFuyao: Bool {
        let target = Bundle.main.object(forInfoDictionaryKey: "FuyaoInputModeID") as? String
            ?? (Bundle.main.object(forInfoDictionaryKey: "TISInputSourceID") as? String).map { $0 + ".Hans" }
        return id == target
    }

    func content(english: Bool, locked: Bool, capsLock: Bool, includeIcon: Bool = true) -> SourceIndicatorContent {
        let glyph: String
        if isFuyao { glyph = english ? "英" : "中" }
        else if id == "com.apple.keylayout.ABC" { glyph = "ABC" }
        else if language.hasPrefix("zh") { glyph = language.hasPrefix("zh-Hant") ? "繁" : "中" }
        else if language.hasPrefix("ja") { glyph = "あ" }
        else if language.hasPrefix("ko") { glyph = "한" }
        else { glyph = String((language.isEmpty ? name : language).prefix(2)).uppercased() }

        var icon: NSImage?
        if includeIcon, let url = Self.value(source, kTISPropertyIconImageURL) as? URL, url.isFileURL {
            icon = NSImage(contentsOf: url)
            if isFuyao || url.lastPathComponent.contains("Template") { icon?.isTemplate = true }
        }
        if includeIcon && (isFuyao && english || id == "com.apple.keylayout.ABC") {
            icon = NSImage(systemSymbolName: "abc", accessibilityDescription: nil)
        }
        let title = isFuyao && english ? keyboardString("英文直输") : name
        return SourceIndicatorContent(title: title, glyph: glyph, icon: icon, locked: locked, capsLock: capsLock)
    }
}
