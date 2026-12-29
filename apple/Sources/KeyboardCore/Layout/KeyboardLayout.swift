// SPDX-License-Identifier: LGPL-2.1-or-later
// Adapted from KeyboardLayouts.kt and FuyaoKeySwipe.kt.
// Copyright 2021–2026 Fcitx5 for Android and FuyaoKeyboard contributors.
import Foundation

public enum SwipeMode: String, Codable, CaseIterable, Sendable { case rich, up, down, off }

public struct LayoutPreferences: Codable, Sendable, Equatable {
    public var swipe: SwipeMode = .rich
    public var hints = true
    public var bottomHint = false
    public var hintSize = 10
    public var richDistance = 18
    public var ordinaryDistance = 24
    public var holdDelay = 400
    public var bubbles = true
    public var moveCursor = true
    // Older mobileLayout.v1 records omit this preference.
    private var deleteByWord: Bool?
    public var swipeDeleteByWord: Bool {
        get { deleteByWord ?? true }
        set { deleteByWord = newValue ? nil : false }
    }
    public var languageKey = true
    public var languageCycles = false
    public var split = false
    public var splitGap = 22
    public var splitBias = 50
    public var sound = true
    public var haptics = true
    public var inlinePreedit = true
    public var tone = 0
    public var hideUnsupported = true
    public var pickerSize = 26
    public var pickerWidth = 48
    public var pickerRows = 4
    public var toolbar = Self.tools
    public var options = SchemaOptions.standard
    public static let tools = ["schemas", "convert", "clipboard", "phrases", "symbols", "emoji", "faces", "options", "split"]
    private static let key = "mobileLayout.v1"

    public init() {}

    public static func load(from defaults: UserDefaults) -> Self {
        guard let data = defaults.data(forKey: key),
              var value = try? JSONDecoder().decode(Self.self, from: data) else { return Self() }
        value.toolbar = value.toolbar.filter { tools.contains($0) }
        value.toolbar += tools.filter { !value.toolbar.contains($0) }
        value.hintSize = min(15, max(8, value.hintSize))
        value.richDistance = min(60, max(8, value.richDistance))
        value.ordinaryDistance = min(60, max(8, value.ordinaryDistance))
        value.holdDelay = min(1200, max(150, value.holdDelay))
        value.splitGap = min(40, max(4, value.splitGap))
        value.splitBias = min(60, max(40, value.splitBias))
        value.pickerRows = min(6, max(2, value.pickerRows))
        value.pickerWidth = min(90, max(36, value.pickerWidth))
        value.pickerSize = min(48, max(14, value.pickerSize))
        return value
    }

    public func save(to defaults: UserDefaults) {
        defaults.set(try? JSONEncoder().encode(self), forKey: Self.key)
    }
}

public enum KeyStroke: Equatable, Sendable {
    case key(String), literal(String)
    case shift, lock, tab, space, delete, enter, submit, second, copy, paste
    case numbers, letters, symbols, emoji, language, nextSchema, schemes, globe

    public var text: String? {
        switch self {
        case .key(let input), .literal(let input): input
        default: nil
        }
    }
}

public struct KeySlot: Equatable, Sendable {
    public let action: KeyStroke
    public let weight: Double
    public let right: Bool

    init(_ action: KeyStroke, _ weight: Double = 1, right: Bool = false) {
        self.action = action
        self.weight = weight
        self.right = right
    }
}

public enum KeyField: Sendable { case text, email, url, numbers, decimal, phone, punctuation }

public struct KeyboardLayout: Sendable {
    public let rows: [[KeySlot]]
    public let split: Bool

    public init(field: KeyField, wide: Bool, landscape: Bool, globe: Bool, preferences p: LayoutPreferences) {
        split = wide && p.split
        var result = [[KeySlot]]()
        func keys(_ string: String) -> [KeySlot] {
            string.map { KeySlot(.key(String($0))) }
        }
        switch field {
        case .numbers, .decimal, .phone, .punctuation:
            if landscape && field != .phone {
                result = [
                    [KeySlot(.symbols)] + keys("123@#%&"),
                    [KeySlot(.delete)] + keys("456+-*/"),
                    [KeySlot(.enter)] + keys("789()[]"),
                    [KeySlot(.letters), KeySlot(.key("0"), 2)] + keys(".,=?") + [KeySlot(.space)]
                ]
            } else {
                result = [
                    keys("+123/"),
                    keys("-456") + [KeySlot(.space)],
                    keys("*789") + [KeySlot(.delete)],
                    [KeySlot(.letters), KeySlot(.key(","), 0.75), KeySlot(.symbols),
                     KeySlot(.key("0"), 1.75), KeySlot(.key(field == .phone ? "#" : "=")),
                     KeySlot(.key("."), 0.75), KeySlot(.enter)]
                ]
            }
        default:
            let email = field == .email
            let web = email || field == .url
            if wide { result.append(keys("1234567890") + [KeySlot(.delete, 1.5)]) }
            result.append((wide ? [KeySlot(.tab, 1.5)] : []) + keys("qwertyuiop"))
            result.append(keys("asdfghjkl") + (wide ? keys(";'") : []))
            var third = [KeySlot(.shift, 1.5)] + keys("zxcvbnm")
            if wide { third += keys(",./") }
            third.append(KeySlot(wide ? .shift : .delete, 1.5))
            result.append(third)
            var bottom = [KeySlot(.numbers), KeySlot(.symbols), KeySlot(.emoji),
                          KeySlot(.key(web ? (email ? "@" : "/") : ","))]
            let space = (p.languageKey ? 3.5 : 4.5) - (web ? 1 : 0) - (globe ? 0.6 : 0)
            bottom.append(KeySlot(.space, space))
            if web { bottom.append(KeySlot(.key("."))) }
            if p.languageKey { bottom.append(KeySlot(p.languageCycles ? .nextSchema : .language)) }
            bottom.append(KeySlot(.enter, 1.5))
            result.append(bottom)
        }
        if globe { result[result.count - 1].insert(KeySlot(.globe), at: 0) }
        if wide && p.split {
            result = result.map { row in
                var left = Array(row.prefix((row.count + 1) / 2))
                var right = Array(row.dropFirst(left.count))
                if row.contains(where: { $0.action == .space }) {
                    left.removeAll { $0.action == .space }
                    right.removeAll { $0.action == .space }
                    left.append(KeySlot(.space, 1.6))
                    right.insert(KeySlot(.space, 1.6), at: 0)
                }
                return left + right.map { KeySlot($0.action, $0.weight, right: true) }
            }
        }
        rows = result
    }
}

public struct Flick: Equatable, Sendable {
    public let up: KeyStroke?
    public let down: KeyStroke?

    init(_ up: KeyStroke? = nil, _ down: KeyStroke? = nil) {
        self.up = up
        self.down = down
    }

    public func resolve(dx: Double, dy: Double, threshold: Double) -> KeyStroke? {
        guard abs(dy) >= threshold, abs(dx) < abs(dy) else { return nil }
        return dy < 0 ? up : down
    }
}

extension KeyboardCatalog {
    public func flick(_ action: KeyStroke, mode: SwipeMode, english ascii: Bool, literalReturn: Bool) -> Flick {
        func localized(_ input: KeyStroke) -> KeyStroke {
            if ascii, let text = input.text, let replacement = english[text] { return .literal(replacement) }
            return input
        }
        if case .key(let value) = action, let symbol = up[value.uppercased()] {
            let letter = value.uppercased()
            let alternate = localized(mode == .rich && letter == "X" ? .literal(symbol) : .key(symbol))
            switch mode {
            case .up: return Flick(alternate)
            case .down: return Flick(nil, alternate)
            case .off: return Flick()
            case .rich:
                let lower: KeyStroke? = switch letter {
                case "C": .copy
                case "V": .paste
                default: down[letter].map { localized(.literal($0)) }
                }
                return Flick(alternate, lower)
            }
        }
        guard mode == .rich else { return Flick() }
        switch action {
        case .space: return Flick(.second)
        case .enter: return literalReturn ? Flick() : Flick(.submit)
        case .shift: return Flick(.tab, .tab)
        case .key(let value):
            if value.count == 1, let number = Int(value), (0...9).contains(number) {
                if ascii { return Flick(.literal(String(Array(")!@#$%^&*(")[number]))) }
                return Flick(.key(String(Array("零壹贰叁肆伍陆柒捌玖")[number])),
                             .key(String(Array("０１２３４５６７８９")[number])))
            }
            switch value {
            case "-": return Flick(localized(.literal("——")))
            case ";": return Flick(.key(":"))
            case "；": return Flick(localized(.literal("：")))
            case "，": return Flick(localized(.literal("《")))
            case ",": return Flick(localized(.literal("。")), .literal("?"))
            case "。": return Flick(localized(.literal("》")))
            case "'": return Flick(.key("\""))
            case "‘": return Flick(localized(.literal("“")))
            case "=": return Flick(.key("+"))
            case "【": return Flick(localized(.literal("「")))
            case "】": return Flick(localized(.literal("」")))
            case "+": return Flick(.key("="))
            default: return Flick()
            }
        default: return Flick()
        }
    }
}
