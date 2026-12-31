// SPDX-License-Identifier: LGPL-2.1-or-later
import Carbon
import KeyboardCore
import SwiftUI
import UniformTypeIdentifiers

struct MacSourceSettings: View {
    @Environment(\.scenePhase) private var phase
    @Environment(\.locale) private var locale
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var options = SourceOptions.current
    @State private var sources = MacInputSource.available
    @State private var chooseApp = false
    @State private var invalidApp = false
    @State private var preview = SourceIndicator()
    @State private var previewSource = MacInputSource.current
    @State private var expandedRule: String?

    private var running: [NSRunningApplication] {
        var seen = Set<String>()
        return NSWorkspace.shared.runningApplications.filter {
            guard $0.activationPolicy == .regular, let id = $0.bundleIdentifier else { return false }
            return id != Bundle.main.bundleIdentifier && options.rules[id] == nil && seen.insert(id).inserted
        }.sorted { ($0.localizedName ?? "").localizedStandardCompare($1.localizedName ?? "") == .orderedAscending }
    }

    var body: some View {
        Form {
            Section {
                Toggle(isOn: $options.enabled) {
                    Label { Text("按应用切换输入法") } icon: { Image.inputSourceLock() }
                }
                sourcePicker("其他应用的默认输入法", selection: $options.defaultID, allowEmpty: true)
                    .disabled(!options.enabled)
                ForEach(options.rules.keys.sorted(), id: \.self) { id in
                    if let rule = options.rules[id] {
                        appRow(id, rule: Binding(
                            get: { options.rules[id] ?? rule },
                            set: { options.rules[id] = .init(sourceID: $0.sourceID, behavior: $0.behavior) }
                        ))
                    }
                }
                Menu {
                    ForEach(running, id: \.processIdentifier) { app in
                        if let id = app.bundleIdentifier {
                            Button { add(id) } label: {
                                Label { Text(verbatim: app.localizedName ?? id) } icon: {
                                    if let icon = app.icon { Image(nsImage: icon) }
                                }
                            }
                        }
                    }
                    Divider()
                    Button("选择其他应用…", systemImage: "folder") { chooseApp = true }
                } label: {
                    Label("添加应用", systemImage: "plus.circle")
                }
                .disabled(sources.isEmpty)
                .fixedSize()
            } header: {
                Text("应用规则")
            } footer: {
                if !NSRunningApplication.runningApplications(withBundleIdentifier: "com.runjuu.Input-Source-Pro").isEmpty {
                    Label("Input Source Pro 正在运行。请只在一处设置同一应用的切换规则。", systemImage: "exclamationmark.triangle")
                }
                Text("锁定后，手动切换也会恢复指定输入法。选择“切入时使用”可临时切换。选择“记住上次”会在本次运行期间恢复上次选择。")
            }

            Section {
                Toggle("在菜单栏显示输入源", isOn: $options.showInMenuBar)
                Toggle("显示输入法提示", isOn: $options.showIndicator)
                if let sample {
                    ViewThatFits(in: .horizontal) {
                        HStack {
                            BadgePreview(content: sample, style: options.style).fixedSize()
                            Spacer()
                            previewButton(sample)
                        }
                        VStack(alignment: .leading, spacing: 8) {
                            BadgePreview(content: sample, style: options.style)
                            previewButton(sample)
                        }
                    }
                }
                if options.showIndicator {
                    Picker("图标样式", selection: $options.style) {
                        Label("简写键帽", systemImage: "abc").tag(SourceIndicatorStyle.compact)
                        Label("输入法图标", systemImage: "app").tag(SourceIndicatorStyle.icon)
                        Label("图标和名称", systemImage: "text.line.first.and.arrowtriangle.forward").tag(SourceIndicatorStyle.detailed)
                    }
                    Picker("显示位置", selection: $options.position) {
                        Label("光标旁", systemImage: "character.cursor.ibeam").tag(SourceIndicatorPosition.caret)
                        Label("鼠标旁", systemImage: "cursorarrow").tag(SourceIndicatorPosition.pointer)
                        Label("屏幕顶部", systemImage: "rectangle.topthird.inset.filled").tag(SourceIndicatorPosition.top)
                        Label("屏幕底部", systemImage: "rectangle.bottomthird.inset.filled").tag(SourceIndicatorPosition.bottom)
                    }
                    Picker("显示时长", selection: $options.duration) {
                        ForEach([0.5, 1, 2, 3], id: \.self) { seconds in
                            Text(Duration.seconds(seconds).formatted(
                                .units(allowed: [.seconds], width: .wide,
                                       fractionalPart: .show(length: seconds < 1 ? 1 : 0)).locale(locale)
                            )).tag(seconds)
                        }
                        Text("常驻显示").tag(0.0)
                    }
                    if options.duration != 0 {
                        Toggle("切换应用时也显示", isOn: $options.showOnActivation)
                        Toggle("进入输入框时也显示", isOn: $options.showOnFocus)
                    }
                    Toggle("显示大写锁定状态", isOn: $options.showCapsLock)
                }
            } header: {
                Text("输入法提示")
            } footer: {
                Text("首次切换到扶摇后，输入法进程会管理这些规则和提示。其他输入法无法提供光标位置时，提示显示在鼠标旁。")
            }
        }
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.18), value: options.showIndicator)
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.15), value: options.duration == 0)
        .onChange(of: options) {
            preview.hide(immediately: true)
            if let expandedRule, options.rules[expandedRule] == nil { self.expandedRule = nil }
            if options != .current { options.save() }
        }
        .onChange(of: phase) { if phase == .active { refresh() } }
        .onReceive(DistributedNotificationCenter.default().publisher(for: SourceOptions.changed)) { _ in
            options = .current
        }
        .onReceive(DistributedNotificationCenter.default().publisher(
            for: .init(kTISNotifyEnabledKeyboardInputSourcesChanged as String)
        )) { _ in refresh() }
        .onReceive(DistributedNotificationCenter.default().publisher(
            for: .init(kTISNotifySelectedKeyboardInputSourceChanged as String)
        )) { _ in previewSource = MacInputSource.current }
        .onDisappear { preview.hide(immediately: true) }
        .fileImporter(isPresented: $chooseApp, allowedContentTypes: [.applicationBundle]) { result in
            guard case .success(let url) = result else { return }
            let granted = url.startAccessingSecurityScopedResource()
            defer { if granted { url.stopAccessingSecurityScopedResource() } }
            guard let id = Bundle(url: url)?.bundleIdentifier, !id.isEmpty, id != Bundle.main.bundleIdentifier else {
                invalidApp = true
                return
            }
            add(id)
        }
        .alert("请选择其他可识别的 Mac 应用。", isPresented: $invalidApp) { Button("好") {} }
    }

    private func refresh() {
        sources = MacInputSource.available
        previewSource = MacInputSource.current
        options = .current
    }

    private var sample: SourceIndicatorContent? {
        (previewSource ?? sources.first)?.content(english: false, locked: false,
            capsLock: options.showCapsLock && NSEvent.modifierFlags.contains(.capsLock))
    }

    private func previewButton(_ content: SourceIndicatorContent) -> some View {
        Button("预览提示", systemImage: "play.fill") {
            preview.show(content, style: options.style, position: options.position,
                         duration: options.duration == 0 ? 2 : options.duration)
        }
        .fixedSize()
    }

    private func add(_ id: String) {
        guard let initial = MacInputSource.current ?? sources.first else { return }
        if options.rules[id] == nil { options.rules[id] = .init(sourceID: initial.id) }
        expandedRule = id
    }

    private func appRow(_ id: String, rule: Binding<SourceOptions.Rule>) -> some View {
        let url = NSWorkspace.shared.urlForApplication(withBundleIdentifier: id)
        let name = url.map { FileManager.default.displayName(atPath: $0.path) } ?? id
        let title = name.hasSuffix(".app") ? String(name.dropLast(4)) : name
        let source = sources.first { $0.id == rule.wrappedValue.sourceID }
        let expanded = Binding(
            get: { expandedRule == id },
            set: { expandedRule = $0 ? id : nil }
        )
        return DisclosureGroup(isExpanded: expanded) {
            Picker("切换方式", selection: rule.behavior) {
                Label { Text("锁定输入法") } icon: { Image.inputSourceLock(filled: true) }
                    .tag(SourceOptions.Behavior.locked)
                Label("切入时使用", systemImage: "macwindow").tag(SourceOptions.Behavior.onActivation)
                Label("记住上次", systemImage: "clock.arrow.circlepath").tag(SourceOptions.Behavior.remember)
            }
            sourcePicker("默认输入法", selection: rule.sourceID)
            Button("移除规则", systemImage: "minus.circle", role: .destructive) { options.rules[id] = nil }
        } label: {
            HStack(spacing: 8) {
                if let url {
                    Image(nsImage: NSWorkspace.shared.icon(forFile: url.path))
                        .resizable().frame(width: 22, height: 22).accessibilityHidden(true)
                }
                Text(verbatim: title).lineLimit(1).truncationMode(.middle).help(title)
                Spacer(minLength: 4)
                if let source {
                    Text(verbatim: source.name).lineLimit(1).truncationMode(.tail).help(source.name)
                        .foregroundStyle(.secondary)
                } else {
                    Label("此输入源未启用", systemImage: "exclamationmark.triangle").foregroundStyle(.secondary)
                }
                behaviorIcon(rule.wrappedValue.behavior)
                    .foregroundStyle(.secondary)
                    .frame(width: 18)
            }
        }
    }

    @ViewBuilder private func behaviorIcon(_ behavior: SourceOptions.Behavior) -> some View {
        switch behavior {
        case .locked: Image.inputSourceLock(filled: true).accessibilityLabel("锁定输入法").help("锁定输入法")
        case .onActivation: Image(systemName: "macwindow").accessibilityLabel("切入时使用").help("切入时使用")
        case .remember: Image(systemName: "clock.arrow.circlepath").accessibilityLabel("记住上次").help("记住上次")
        }
    }

    private func sourcePicker(_ label: LocalizedStringKey, selection: Binding<String>, allowEmpty: Bool = false) -> some View {
        Picker(label, selection: selection) {
            if allowEmpty { Text("不切换").tag("") }
            if !selection.wrappedValue.isEmpty && !sources.contains(where: { $0.id == selection.wrappedValue }) {
                Text("此输入源未启用").tag(selection.wrappedValue)
            }
            ForEach(sources) { source in Text(verbatim: source.name).tag(source.id) }
        }
    }

    private struct BadgePreview: NSViewRepresentable {
        let content: SourceIndicatorContent
        let style: SourceIndicatorStyle
        func makeNSView(context: Context) -> SourceIndicatorBadge { SourceIndicatorBadge(content: content, style: style) }
        func updateNSView(_ view: SourceIndicatorBadge, context: Context) { view.update(content: content, style: style) }
    }
}
