// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI

struct MacLayoutSettings: View {
    var search = ""
    @AppStorage(CandidateStyle.key, store: KeyboardStorage.defaults) private var styleData = Data()

    var body: some View {
        CandidateStyleEditor(search: search, style: Binding(
            get: { CandidateStyle.load(styleData) },
            set: { styleData = $0.encoded }
        ))
    }
}

private struct CandidateStyleEditor: View {
    let search: String
    @Binding var style: CandidateStyle
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var locale
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast
    private var opaque: Bool { reduceTransparency || contrast == .increased }
    @SceneStorage("settings.candidateSection") private var savedTab = CandidateStyle.Group.layout
    @State private var searchTab: CandidateStyle.Group?
    private var tab: CandidateStyle.Group { searchTab ?? savedTab }
    @State private var example = CandidatePreview.Example.words
    @State private var previewAppearance: CandidateStyle.Appearance?
    @State private var expanded = false
    @State private var confirmingReset = false
    @State private var sampleText = ""

    private var dark: Bool? {
        switch previewAppearance {
        case .none: nil
        case .system: scheme == .dark
        case .light: false
        case .dark: true
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text("候选窗类型")
                Spacer()
                Picker("候选窗类型", selection: $style.window) {
                    ForEach(CandidateStyle.Window.allCases, id: \.self) { Text($0.title).tag($0) }
                }
                .labelsHidden()
                .fixedSize()
                resetAll
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 10)
            Divider()
            if style.window == .fuyao { customEditor }
            else { systemEditor }
        }
        .onChange(of: style.window) {
            if style.window == .fuyao { sampleText = "" }
            expanded = false
        }
    }

    private var systemEditor: some View {
        Form {
            Section {
                metricRow(.wordSize)
            } header: {
                Text("系统候选窗")
            } footer: {
                Text("macOS 负责排列和定位。候选字号与扶摇共用，切回扶摇后可继续调整玻璃、配色和布局。")
            }
            Section {
                TextField("切换到扶摇输入法，在这里试输入", text: $sampleText, axis: .vertical)
                    .lineLimit(2...6)
                    .privacySensitive()
                Button("清空试输入") { sampleText = "" }.disabled(sampleText.isEmpty)
            } header: {
                Text("试输入")
            } footer: {
                Text("九键、筛选候选、转换工具和上屏联想仍使用扶摇候选窗。")
            }
        }
        .formStyle(.grouped)
    }

    private var customEditor: some View {
        GeometryReader { geometry in
            let margin: CGFloat = geometry.size.width < 370 ? 10 : 20
            let available = CGSize(width: max(0, geometry.size.width - margin * 2), height: geometry.size.height * 0.4)
            VStack(spacing: 0) {
                VStack(spacing: 12) {
                    previewControls
                    CandidatePreview(example: example, style: style, dark: dark, expanded: $expanded, available: available)
                        .frame(maxWidth: .infinity, alignment: .top)
                    ViewThatFits(in: .horizontal) {
                        sectionPicker.pickerStyle(.segmented).fixedSize()
                        sectionPicker.pickerStyle(.menu)
                    }
                }
                .padding(.horizontal, margin)
                .padding(.vertical, 12)
                Divider()
                ZStack {
                    Form {
                        switch tab {
                        case .layout: layoutOptions
                        case .type: fontOptions
                        case .colors: colors
                        case .effects: effects
                        }
                    }
                    .formStyle(.grouped)
                    .id(tab)
                    .transition(.opacity)
                }
                .animation(reduceMotion || !style.animations ? nil : .easeInOut(duration: 0.15), value: tab)
                .frame(maxHeight: .infinity)
            }
        }
        .onChange(of: style.appearance) { previewAppearance = nil }
        .onChange(of: search, initial: true) {
            searchTab = CandidateStyle.Group.matching(search, locale: locale)
            let term = search.trimmingCharacters(in: .whitespacesAndNewlines)
            for sample in CandidatePreview.Example.allCases {
                var name = sample.title
                name.locale = locale
                if String(localized: name).localizedCaseInsensitiveCompare(term) == .orderedSame {
                    example = sample
                    break
                }
            }
        }
    }

    private var sectionPicker: some View {
        Picker("外观设置", selection: Binding(
            get: { tab },
            set: { savedTab = $0; searchTab = nil }
        )) {
            ForEach(CandidateStyle.Group.allCases, id: \.self) { Text($0.title).tag($0) }
        }
        .labelsHidden()
    }

    private var previewControls: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 10) {
                Text("候选预览").font(.headline).fixedSize()
                samplePicker
                Spacer(minLength: 0)
                appearancePicker
                expansionPicker.pickerStyle(.segmented)
            }
            HStack(spacing: 8) {
                samplePicker
                Spacer(minLength: 0)
                appearancePicker
                expansionPicker.pickerStyle(.segmented)
            }
            HStack {
                samplePicker
                Spacer(minLength: 0)
                previewMenu
            }
        }
    }

    private var samplePicker: some View {
        Picker("预览内容", selection: $example) {
            ForEach(CandidatePreview.Example.allCases, id: \.self) { Text($0.title).tag($0) }
        }
        .labelsHidden()
        .fixedSize()
        .help("预览内容")
    }

    private var appearancePicker: some View {
        Picker("预览外观", selection: Binding(
            get: { previewAppearance ?? style.appearance },
            set: { previewAppearance = $0 }
        )) {
            ForEach(CandidateStyle.Appearance.allCases, id: \.self) { Text($0.title).tag($0) }
        }
        .labelsHidden()
        .fixedSize()
        .help("预览外观")
    }

    private var expansionPicker: some View {
        Picker("预览布局", selection: Binding(
            get: { expanded && example != .suggestion },
            set: { expanded = $0 }
        )) {
            Text("收起").tag(false)
            Text("展开").tag(true)
        }
        .labelsHidden()
        .fixedSize()
        .disabled(example == .suggestion)
    }

    private var previewMenu: some View {
        Menu("候选预览", systemImage: "ellipsis.circle") {
            appearancePicker.pickerStyle(.inline)
            Divider()
            expansionPicker.pickerStyle(.inline)
        }
        .menuStyle(.borderlessButton)
        .labelStyle(.iconOnly)
        .fixedSize()
    }

    private var resetAll: some View {
        Button("还原全部外观设置", systemImage: "arrow.counterclockwise") { confirmingReset = true }
            .labelStyle(.iconOnly)
            .help("还原全部外观设置")
            .disabled(style.isDefault)
            .confirmationDialog("还原全部外观设置？", isPresented: $confirmingReset, titleVisibility: .visible) {
                Button("还原默认设置", role: .destructive) {
                    style = CandidateStyle()
                    previewAppearance = nil
                    example = .words
                    expanded = false
                }
                Button("取消", role: .cancel) {}
            } message: {
                Text("将切回扶摇候选窗，并还原布局、字体回退顺序、配色和效果。")
            }
    }

    @ViewBuilder private var layoutOptions: some View {
        Section("候选窗口") {
            Picker("排列方式", selection: $style.mode) {
                ForEach(CandidateStyle.Mode.allCases, id: \.self) { Text($0.title).tag($0) }
            }
            Toggle("显示编码", isOn: $style.showCode)
            Toggle("显示注释", isOn: $style.showComments)
            Toggle("显示候选编号", isOn: $style.showNumbers)
            Toggle("展开时显示筛选栏", isOn: $style.showFilters)
        }
        Section("尺寸与间距") { metrics(.layout) }
    }

    @ViewBuilder private var fontOptions: some View {
        CandidateFontSettings(names: $style.fontNames)
        Section {
            Picker("系统字重", selection: $style.weight) {
                ForEach(CandidateStyle.Weight.allCases, id: \.self) { Text($0.title).tag($0) }
            }
            metrics(.type)
        } header: {
            Text("字号与字重")
        } footer: {
            if !style.fontNames.isEmpty { Text("手动添加的字体保留所选字重。") }
        }
    }

    @ViewBuilder private var colors: some View {
        Section {
            metricRow(.glassTint).disabled(opaque)
        } footer: {
            if opaque {
                Text("系统已降低透明度或增强对比度，候选窗暂用不透明背景。")
            } else if style[.glassTint] == 0 {
                Text("调高玻璃着色强度后，所选颜色才会生效。")
            }
        }
        Section {
            ForEach(CandidateStyle.Ink.allCases, id: \.self) { ink in
                HStack {
                    Text(ink.title)
                    Spacer(minLength: 8)
                    swatch(ink, dark: false)
                    swatch(ink, dark: true)
                }
                .disabled(ink == .background && opaque)
            }
        } header: {
            HStack {
                Text("配色")
                Spacer()
                Text("浅色").frame(width: 76)
                Text("深色").frame(width: 76)
            }
        }
    }

    private func swatch(_ ink: CandidateStyle.Ink, dark: Bool) -> some View {
        let appearance = dark ? Text("深色") : Text("浅色")
        var restored = style
        restored.setColor(nil, for: ink, dark: dark)
        let color = Binding<Color>(
            get: { Color(nsColor: style.color(ink, dark: dark)) },
            set: {
                style.setColor(NSColor($0), for: ink, dark: dark)
                previewAppearance = dark ? .dark : .light
            }
        )
        return HStack(spacing: 6) {
            ColorPicker(selection: color, supportsOpacity: true) { Text("\(appearance)的\(Text(ink.title))") }
                .labelsHidden()
            Button("还原默认颜色", systemImage: "arrow.uturn.backward") {
                style.setColor(nil, for: ink, dark: dark)
                previewAppearance = dark ? .dark : .light
            }
            .buttonStyle(.borderless)
            .labelStyle(.iconOnly)
            .disabled(restored == style)
            .accessibilityLabel(Text("还原\(appearance)的\(Text(ink.title))"))
            .help("还原默认颜色")
        }
        .frame(width: 76)
    }

    @ViewBuilder private var effects: some View {
        Section("窗口效果") {
            Picker("窗口外观", selection: $style.appearance) {
                ForEach(CandidateStyle.Appearance.allCases, id: \.self) { Text($0.title).tag($0) }
            }
            Picker("背景材质", selection: $style.material) {
                ForEach(CandidateStyle.Material.allCases, id: \.self) { Text($0.title).tag($0) }
            }
            .disabled(opaque)
            Toggle("玻璃交互反馈", isOn: $style.glassInteraction)
                .disabled(opaque || reduceMotion || !style.animations)
            if opaque {
                Label("系统已降低透明度或增强对比度，候选窗暂用不透明背景。", systemImage: "accessibility")
                    .foregroundStyle(.secondary)
            }
            Toggle("窗口阴影", isOn: $style.shadow)
            Toggle("切换动画", isOn: $style.animations)
            if reduceMotion && style.animations {
                Label("系统已开启“减弱动态效果”，候选窗口会直接切换。", systemImage: "accessibility")
                    .foregroundStyle(.secondary)
            }
        }
        Section {
            metricRow(.glassTint).disabled(opaque)
        } footer: {
            Text("在“配色”中设置浅色和深色的玻璃着色。强度为 0% 时使用 Liquid Glass 原色，模糊程度由系统决定。")
        }
        Section { metrics(.effects) }
    }

    private func metrics(_ group: CandidateStyle.Group) -> some View {
        ForEach(CandidateStyle.Metric.allCases.filter {
            $0.group == group && $0 != .glassTint
        }, id: \.self) { metric in
            metricRow(metric).disabled(metric == .duration && (!style.animations || reduceMotion))
        }
    }

    private func metricRow(_ metric: CandidateStyle.Metric) -> some View {
        CandidateMetricRow(metric: metric, standard: style.standard(for: metric), value: Binding(
            get: { style[metric] },
            set: { style[metric] = $0 }
        )).id(metric)
    }
}

private struct CandidateMetricRow: View {
    let metric: CandidateStyle.Metric
    let standard: CGFloat
    @Binding var value: CGFloat
    @Environment(\.locale) private var locale
    @Environment(\.layoutDirection) private var direction
    @ScaledMetric private var titleWidth: CGFloat = 128
    @State private var draft: String?
    @FocusState private var editing: Bool

    private func formatted(_ number: CGFloat) -> String {
        Double(number).formatted(.number.locale(locale).grouping(.never).precision(.fractionLength(0...2)))
    }

    private var range: String {
        "\(formatted(metric.range.lowerBound))–\(formatted(metric.range.upperBound))"
    }

    private var enteredValue: CGFloat? {
        guard let draft else { return nil }
        let text = draft.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: locale.decimalSeparator ?? ".", with: ".")
        guard let number = Double(text), number.isFinite else { return nil }
        return CGFloat(number)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 12) {
                    Text(metric.title)
                        .frame(width: titleWidth, alignment: .leading)
                        .fixedSize(horizontal: false, vertical: true)
                    controls
                }
                VStack(alignment: .leading, spacing: 6) {
                    Text(metric.title)
                    controls
                }
            }
            if draft != nil, enteredValue.map(metric.range.contains) != true {
                Label("请输入范围内的数值（\(range)）。", systemImage: "exclamationmark.circle")
                    .font(.callout)
                    .foregroundStyle(.secondary)
            }
        }
        .onChange(of: editing) { if !editing { commitDraft() } }
        .onChange(of: value) { draft = nil }
        .onDisappear(perform: commitDraft)
    }

    private var controls: some View {
        HStack(spacing: 8) {
            // A stepped macOS slider lays out every tick, including over a thousand
            // for the window width. Round only the selected value, as for typed edits.
            Slider(value: Binding(get: { value }, set: setValue), in: metric.range) { Text(metric.title) }
                .labelsHidden()
                .frame(minWidth: 90)
                .onKeyPress(keys: [.leftArrow, .rightArrow, .upArrow, .downArrow]) { key in
                    guard key.modifiers.isDisjoint(with: [.command, .control, .option, .shift]) else { return .ignored }
                    let forward = direction == .rightToLeft ? KeyEquivalent.leftArrow : .rightArrow
                    adjust(increasing: key.key == .upArrow || key.key == forward)
                    return .handled
                }
                .accessibilityValue(Text(verbatim: [formatted(value), metric.unit].filter { !$0.isEmpty }.joined(separator: " ")))
                .accessibilityAdjustableAction { action in
                    switch action {
                    case .increment: adjust(increasing: true)
                    case .decrement: adjust(increasing: false)
                    @unknown default: break
                    }
                }
            TextField(text: Binding(get: { draft ?? formatted(value) }, set: { draft = $0 })) {
                Text(metric.title)
            }
            .labelsHidden()
            .multilineTextAlignment(.trailing)
            .monospacedDigit()
            .frame(width: 50)
            .focused($editing)
            .onSubmit(commitDraft)
            .onExitCommand { draft = nil; editing = false }
            .help(range)
            Text(verbatim: metric.unit)
                .font(.caption)
                .foregroundStyle(.secondary)
                .frame(width: 19, alignment: .leading)
                .accessibilityHidden(true)
            Button("还原默认值", systemImage: "arrow.uturn.backward") {
                draft = nil
                value = standard
            }
            .buttonStyle(.borderless)
            .labelStyle(.iconOnly)
            .disabled(value == standard && draft == nil)
            .accessibilityLabel(Text("还原\(Text(metric.title))"))
            .help("默认值为 \(formatted(standard))")
        }
    }

    private func setValue(_ proposed: CGFloat) {
        draft = nil
        let rounded = metric.validated(proposed)
        if rounded != value { value = rounded }
    }

    private func adjust(increasing: Bool) {
        setValue(value + (increasing ? metric.step : -metric.step))
    }

    private func commitDraft() {
        if let enteredValue, metric.range.contains(enteredValue) { setValue(enteredValue) }
        else { draft = nil }
    }
}
