// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import KeyboardCore

/// Stored in the channel's shared preferences. Only explicit size and color overrides
/// are persisted, so new controls inherit the same defaults in both processes.
struct CandidateStyle: Codable, Equatable {
    static let key = "macCandidateStyle.v1"
    enum Mode: String, Codable, CaseIterable {
        case compact, paged, vertical
        var title: LocalizedStringResource {
            switch self { case .compact: "紧凑横排"; case .paged: "分页横排"; case .vertical: "纵向排列" }
        }
    }
    enum Window: String, CaseIterable {
        case fuyao, systemRow, systemColumn, systemGrid

        var title: LocalizedStringResource {
            switch self {
            case .fuyao: "扶摇 · Liquid Glass"
            case .systemRow: "系统单行"
            case .systemColumn: "系统单列"
            case .systemGrid: "系统网格"
            }
        }
    }

    enum Material: String, CaseIterable {
        case regular, clear

        var title: LocalizedStringResource {
            switch self {
            case .regular: "标准玻璃"
            case .clear: "清透玻璃"
            }
        }
    }

    enum Appearance: String, Codable, CaseIterable {
        case system, light, dark
        var title: LocalizedStringResource {
            switch self { case .system: "跟随系统"; case .light: "浅色"; case .dark: "深色" }
        }
    }
    enum Weight: String, Codable, CaseIterable {
        case regular, medium, semibold, bold
        var title: LocalizedStringResource {
            switch self { case .regular: "常规"; case .medium: "中等"; case .semibold: "半粗体"; case .bold: "粗体" }
        }
        var value: NSFont.Weight {
            switch self { case .regular: .regular; case .medium: .medium; case .semibold: .semibold; case .bold: .bold }
        }
    }
    enum Group: String, CaseIterable {
        case layout, type, colors, effects

        var title: LocalizedStringResource {
            switch self {
            case .layout: "布局"
            case .type: "字体"
            case .colors: "配色"
            case .effects: "效果"
            }
        }

        private var terms: [LocalizedStringResource] {
            let labels: [LocalizedStringResource] = switch self {
            case .layout: ["排列方式", "显示编码", "显示注释", "显示候选编号", "展开时显示筛选栏", "尺寸与间距",
                           "候选窗类型", "系统候选窗", "IMKCandidates"] + Window.allCases.dropFirst().map(\.title)
            case .type: ["字体回退顺序", "系统字重", "字号与字重", "添加字体…", "archive.Font"]
            case .colors: ["浅色", "深色"] + Ink.allCases.map(\.title)
            case .effects: ["窗口外观", "背景材质", "Liquid Glass", "玻璃交互反馈", "窗口阴影", "切换动画", "减弱动态效果"]
                + Material.allCases.map(\.title)
            }
            return [title] + labels + Metric.allCases.filter { $0.group == self }.map(\.title)
        }

        static func matching(_ query: String, locale: Locale) -> Self? {
            let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !term.isEmpty else { return nil }
            // Prefer the actual color for "Glass tint", but open Effects for
            // broader material searches such as "Glass".
            var partial: Self?
            for group in [Self.layout, .type, .effects, .colors] {
                for resource in group.terms {
                    var name = resource
                    name.locale = locale
                    let title = String(localized: name)
                    if title.localizedCaseInsensitiveCompare(term) == .orderedSame { return group }
                    if partial == nil, title.localizedStandardContains(term) { partial = group }
                }
            }
            return partial
        }
    }
    enum Metric: String, CaseIterable {
        case width, rows, columns, rowHeight, padding, gap, inset, numberGap, lineGap
        case wordSize, numberSize, noteSize, codeSize, controlSize
        case corner, highlightCorner, border, separator, glassTint, duration

        private var spec: (LocalizedStringResource, Group, CGFloat, ClosedRange<CGFloat>, CGFloat) {
            switch self {
            case .width: ("候选窗口宽度", .layout, 680, 160...1440, 1)
            case .rows: ("可见行数", .layout, 5, 1...12, 1)
            case .columns: ("每行候选数", .layout, 6, 1...12, 1)
            case .rowHeight: ("最小行高", .layout, 29, 22...72, 1)
            case .padding: ("候选左右留白", .layout, 6, 1...24, 0.5)
            case .gap: ("词间距", .layout, 6.5, 0...24, 0.5)
            case .inset: ("面板内边距", .layout, 2.5, 0...16, 0.5)
            case .numberGap: ("序号与文字间距", .layout, 4.5, 0...16, 0.5)
            case .lineGap: ("与输入行间距", .layout, 4, 0...32, 0.5)
            case .wordSize: ("候选字号", .type, 15.5, 10...44, 0.5)
            case .numberSize: ("序号字号", .type, 8.5, 7...26, 0.5)
            case .noteSize: ("注释字号", .type, 11, 8...32, 0.5)
            case .codeSize: ("编码字号", .type, 13, 9...32, 0.5)
            case .controlSize: ("翻页与筛选字号", .type, 15, 10...22, 0.5)
            case .corner: ("面板圆角", .effects, 15, 0...40, 0.5)
            case .highlightCorner: ("高亮圆角", .effects, 12, 0...32, 0.5)
            case .border: ("边框宽度", .effects, 0, 0...4, 0.25)
            case .separator: ("分隔线宽度", .effects, 0.5, 0...3, 0.25)
            case .glassTint: ("玻璃着色强度", .effects, 0, 0...100, 1)
            case .duration: ("过渡时长", .effects, 200, 0...400, 10)
            }
        }
        var title: LocalizedStringResource { spec.0 }
        var group: Group { spec.1 }
        var standard: CGFloat { spec.2 }
        var range: ClosedRange<CGFloat> { spec.3 }
        var step: CGFloat { spec.4 }
        var unit: String {
            switch self {
            case .columns, .rows: ""
            case .duration: "ms"
            case .glassTint: "%"
            default: "pt"
            }
        }
        func validated(_ value: CGFloat) -> CGFloat {
            guard value.isFinite else { return standard }
            return min(range.upperBound, max(range.lowerBound, (value / step).rounded() * step))
        }
    }
    enum Ink: String, CaseIterable {
        case background, text, number, comment, code, selection, selectedText, selectedNumber, hover
        case border, separator, control, filter
        fileprivate var spec: (LocalizedStringResource, UInt32, UInt32) {
            switch self {
            case .background: ("玻璃着色", 0xEEEEEEFF, 0x2D2D30FF)
            case .text: ("候选文字", 0x252525FF, 0xF1F1F3FF)
            case .number: ("候选序号", 0x626266FF, 0xB8B8BDFF)
            case .comment: ("候选注释", 0x616166FF, 0xBBBBBEFF)
            case .code: ("预输入编码", 0x48484AFF, 0xD5D5DAFF)
            case .selection: ("高亮背景", 0xA6BE5CFF, 0x789037FF)
            case .selectedText: ("高亮文字", 0xFFFFFFFF, 0xFFFFFFFF)
            case .selectedNumber: ("高亮序号", 0xFFFFFFFF, 0xFFFFFFFF)
            case .hover: ("悬停背景", 0x00000012, 0xFFFFFF1F)
            case .border: ("面板边框", 0x00000047, 0xFFFFFF48)
            case .separator: ("分隔线", 0x00000018, 0xFFFFFF22)
            case .control: ("翻页与展开按钮", 0x39393BFF, 0xE0E0E3FF)
            case .filter: ("筛选文字", 0x171719FF, 0xF8F8FAFF)
            }
        }
        var title: LocalizedStringResource { spec.0 }
    }

    var mode = Mode.compact
    var appearance = Appearance.system
    var fontNames: [String] = []
    var weight = Weight.medium
    var showCode = false
    var showComments = false
    var showNumbers = true
    var showFilters = true
    var shadow = true
    var animations = true
    // Encode the v1 field for rollback. It no longer selects a rendering path.
    private var blur: Bool? = true
    private var windowName: String?
    private var materialName: String?
    private var interactiveGlass: Bool?

    var window: Window {
        get { windowName.flatMap(Window.init(rawValue:)) ?? .fuyao }
        set { windowName = newValue == .fuyao ? nil : newValue.rawValue }
    }

    var material: Material {
        get { materialName.flatMap(Material.init(rawValue:)) ?? .regular }
        set { materialName = newValue == .regular ? nil : newValue.rawValue }
    }

    var glassInteraction: Bool {
        get { interactiveGlass ?? false }
        set { interactiveGlass = newValue ? true : nil }
    }
    private var sizes: [String: CGFloat] = [:]
    private var colors: [String: UInt32] = [:]

    static func load(_ data: Data) -> Self {
        if !data.isEmpty, var style = try? JSONDecoder().decode(Self.self, from: data) {
            if let legacy = style.sizes.removeValue(forKey: "expandedWidth"), style.sizes[Metric.width.rawValue] == nil {
                style[.width] = legacy
            }
            return style
        }
        var style = Self()
        let defaults = KeyboardStorage.defaults
        if defaults.bool(forKey: "verticalCandidates") { style.mode = .vertical }
        if defaults.object(forKey: "hidePreedit") != nil { style.showCode = !defaults.bool(forKey: "hidePreedit") }
        if defaults.object(forKey: "hideComments") != nil { style.showComments = !defaults.bool(forKey: "hideComments") }
        return style
    }

    var encoded: Data { (try? JSONEncoder().encode(self)) ?? Data() }

    var isDefault: Bool {
        // Retain rollback data without making the Reset button appear active.
        var defaults = Self()
        defaults.blur = blur
        defaults.sizes["opacity"] = sizes["opacity"]
        return self == defaults
    }

    static let disclosureWidth: CGFloat = 28
    var minimumCellWidth: CGFloat {
        self[.wordSize] + (showNumbers ? self[.numberSize] + self[.numberGap] : 0) + 2 * self[.padding]
    }
    var windowWidth: CGFloat {
        // Reserve the disclosure even when it moves into the footer.
        let minimum = minimumCellWidth * self[.columns] + 2 * self[.inset] + Self.disclosureWidth
        return ceil(max(self[.width], minimum))
    }

    func transitionDuration(expanding: Bool) -> Double {
        guard animations else { return 0 }
        let duration = Double(self[.duration]) / 1_000
        // A custom duration applies in both directions.
        return !expanding && sizes[Metric.duration.rawValue] == nil ? 0.24 : duration
    }

    // The paged row uses larger numbers and a roomier selection than the capsule.
    func standard(for metric: Metric) -> CGFloat {
        if mode == .compact {
            switch metric {
            case .width: return 398
            case .wordSize: return 16
            case .numberSize: return 8
            case .numberGap, .padding: return 5
            case .gap: return 4
            default: break
            }
        }
        guard mode == .paged else { return metric.standard }
        switch metric {
        case .rowHeight: return 36
        case .numberSize: return 11.5
        case .inset: return 4.5
        case .padding: return 8
        case .highlightCorner: return 10
        default: return metric.standard
        }
    }

    subscript(_ metric: Metric) -> CGFloat {
        get { sizes[metric.rawValue].map(metric.validated) ?? standard(for: metric) }
        set {
            let value = metric.validated(newValue)
            sizes[metric.rawValue] = value == standard(for: metric) ? nil : value
        }
    }

    func overrideColor(_ ink: Ink, dark: Bool) -> NSColor? {
        colors[(dark ? "dark." : "light.") + ink.rawValue].map(Self.color)
    }

    @MainActor func color(_ ink: Ink, dark: Bool) -> NSColor {
        if let custom = overrideColor(ink, dark: dark) { return custom }
        switch ink {
        case .selection:
            // Resolve each swatch in its own appearance, even when the editor
            // and the preview use different appearances.
            var fill = NSColor.selectedContentBackgroundColor
            NSAppearance(named: dark ? .darkAqua : .aqua)?.performAsCurrentDrawingAppearance {
                fill = fill.usingColorSpace(.sRGB) ?? fill
            }
            return fill
        case .selectedText, .selectedNumber:
            return KeyboardContrast.useBlack(on: color(.selection, dark: dark).cgColor) ? .black : .white
        default: break
        }
        switch (mode, ink, dark) {
        case (.compact, .text, false): return Self.color(0x242424FF)
        case (.compact, .separator, false): return Self.color(0x00000010)
        case (.paged, .number, false): return Self.color(0x393939FF)
        default: return Self.color(dark ? ink.spec.2 : ink.spec.1)
        }
    }

    private static func color(_ value: UInt32) -> NSColor {
        func channel(_ shift: Int) -> CGFloat { CGFloat((value >> shift) & 255) / 255 }
        return NSColor(srgbRed: channel(24), green: channel(16), blue: channel(8), alpha: channel(0))
    }

    mutating func setColor(_ color: NSColor?, for ink: Ink, dark: Bool) {
        let key = (dark ? "dark." : "light.") + ink.rawValue
        colors[key] = color?.usingColorSpace(.sRGB).map {
            [$0.redComponent, $0.greenComponent, $0.blueComponent, $0.alphaComponent].reduce(UInt32(0)) {
                ($0 << 8) | UInt32((min(1, max(0, $1)) * 255).rounded())
            }
        }
    }
}
