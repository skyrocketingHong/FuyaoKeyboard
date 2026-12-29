// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI
import UniformTypeIdentifiers

private struct KeyboardPreview: UIViewRepresentable {
    var preferences: LayoutPreferences
    var english: Bool
    var wide: Bool

    func makeUIView(context: Context) -> UIStackView {
        let stack = UIStackView(arrangedSubviews: [KeyboardBar(), KeyboardSurface()])
        stack.axis = .vertical
        stack.backgroundColor = .systemGroupedBackground
        stack.arrangedSubviews.first?.heightAnchor.constraint(equalToConstant: 44).isActive = true
        stack.isUserInteractionEnabled = false
        stack.accessibilityElementsHidden = true
        return stack
    }

    func updateUIView(_ stack: UIStackView, context: Context) {
        let traits = KeyTraits(wide: wide, english: english, preferences: preferences)
        (stack.arrangedSubviews[0] as? KeyboardBar)?.tools(traits) { _ in }
        (stack.arrangedSubviews[1] as? KeyboardSurface)?.configure(traits)
    }
}

struct MobileLayoutSettings: View {
    @State private var settings = LayoutPreferences.load(from: KeyboardStorage.defaults)
    @State private var english = false
    @State private var option = ""
    @State private var filePicker = false
    @State private var downloading = false
    @State private var message: String?
    @State private var hasFont = FileManager.default.fileExists(atPath: KeyboardFont.location.path)
    @State private var confirmRemoval = false
    @State private var version = EmojiRelease.builtinVersion
    @Environment(\.verticalSizeClass) private var verticalSizeClass

    private var preview: some View {
        GeometryReader { frame in
            KeyboardPreview(preferences: settings, english: english,
                            wide: UIDevice.current.userInterfaceIdiom == .pad && frame.size.width >= 600)
        }
        .frame(height: verticalSizeClass == .compact ? 180 : 264)
        .listRowInsets(EdgeInsets())
        .accessibilityLabel(keyboardString("键盘预览"))
    }

    var body: some View {
        Form {
            Section {
                preview
                Toggle(keyboardString("预览英文键盘"), isOn: $english)
            }
            layout
            gestures
            picker
            tools
        }
        .navigationTitle(keyboardString("布局与手势"))
        .onChange(of: settings) { _, next in next.save(to: KeyboardStorage.defaults) }
        .fileImporter(isPresented: $filePicker, allowedContentTypes: [.font]) { result in
            do {
                let url = try result.get()
                guard url.startAccessingSecurityScopedResource() else { throw CocoaError(.fileReadNoPermission) }
                defer { url.stopAccessingSecurityScopedResource() }
                let data = try Data(contentsOf: url, options: .mappedIfSafe)
                guard KeyboardFont.load(data, size: 24) != nil else { throw CocoaError(.fileReadCorruptFile) }
                try FileManager.default.createDirectory(at: KeyboardStorage.sharedRoot, withIntermediateDirectories: true)
                try data.write(to: KeyboardFont.location, options: .atomic)
                hasFont = true
                message = keyboardString("补字字体已更新。")
            } catch {
                message = keyboardString("未导入。请选择 32 MiB 以内的有效字体文件。")
            }
        }
        .confirmationDialog(keyboardString("移除补字字体？"), isPresented: $confirmRemoval) {
            Button(keyboardString("移除"), role: .destructive) {
                do { try FileManager.default.removeItem(at: KeyboardFont.location); hasFont = false }
                catch { message = keyboardString("移除失败。") }
            }
        }
        .task {
            version = await Task.detached {
                KeyboardCatalog.bundled.flatMap(EmojiRelease.installed)?.version ?? EmojiRelease.builtinVersion
            }.value
        }
    }

    @ViewBuilder private var layout: some View {
        Section(keyboardString("布局")) {
            Toggle(keyboardString("显示中英键"), isOn: $settings.languageKey)
            if settings.languageKey {
                Toggle(keyboardString("点按中英键轮换方案"), isOn: $settings.languageCycles)
            }
            Toggle(keyboardString("在输入框显示预编辑"), isOn: $settings.inlinePreedit)
            if UIDevice.current.userInterfaceIdiom == .pad {
                Toggle(keyboardString("左右分隔"), isOn: $settings.split)
                if settings.split {
                    step(keyboardString("中央留白"), $settings.splitGap, 4...40, unit: .percent)
                    step(keyboardString("左侧宽度"), $settings.splitBias, 40...60, unit: .percent)
                }
            }
        }
    }

    @ViewBuilder private var gestures: some View {
        Section(keyboardString("滑动与反馈")) {
            Picker(keyboardString("划动符号"), selection: $settings.swipe) {
                Text(keyboardString("丰富符号")).tag(SwipeMode.rich)
                Text(keyboardString("上划")).tag(SwipeMode.up)
                Text(keyboardString("下划")).tag(SwipeMode.down)
                Text(keyboardString("关闭")).tag(SwipeMode.off)
            }
            Toggle(keyboardString("符号标注"), isOn: $settings.hints)
            if settings.hints {
                if settings.swipe != .rich {
                    Toggle(keyboardString("在底部标注"), isOn: $settings.bottomHint)
                }
                step(keyboardString("副标字号"), $settings.hintSize, 8...15)
            }
            step(keyboardString("普通划动距离"), $settings.ordinaryDistance, 8...60)
            step(keyboardString("丰富符号划动距离"), $settings.richDistance, 8...60)
            step(keyboardString("长按延迟"), $settings.holdDelay, 150...1200, by: 25, unit: .milliseconds)
            Toggle(keyboardString("按键气泡"), isOn: $settings.bubbles)
            Toggle(keyboardString("空格滑动移光标"), isOn: $settings.moveCursor)
            Toggle(keyboardString("按键音"), isOn: $settings.sound)
            Toggle(keyboardString("触感反馈"), isOn: $settings.haptics)
        }
    }

    @ViewBuilder private var picker: some View {
        Section(keyboardString("符号与表情")) {
            Picker(keyboardString("默认肤色"), selection: $settings.tone) {
                ForEach(0...5, id: \.self) { index in Text(EmojiRelease.tinted("👍", tone: index)).tag(index) }
            }
            Toggle(keyboardString("隐藏不支持的表情"), isOn: $settings.hideUnsupported)
            step(keyboardString("字号"), $settings.pickerSize, 14...48)
            step(keyboardString("格宽"), $settings.pickerWidth, 36...90)
            step(keyboardString("行数"), $settings.pickerRows, 2...6, unit: .count)
            Button(hasFont ? keyboardString("更换补字字体") : keyboardString("导入补字字体")) {
                filePicker = true
            }
            if hasFont {
                Button(keyboardString("移除补字字体"), role: .destructive) { confirmRemoval = true }
            }
            LabeledContent(keyboardString("Unicode 表情清单"), value: version)
            Button {
                downloading = true
                Task { await updateEmoji() }
            } label: {
                HStack {
                    Text(keyboardString("检查并更新清单"))
                    if downloading { ProgressView() }
                }
            }.disabled(downloading)
            if let message { Text(message).font(.footnote).foregroundStyle(.secondary) }
            LicenseLink("汉字数据许可", file: "cjk_notices")
            LicenseLink("表情数据许可", file: "emoji_licenses")
        }
    }

    @ViewBuilder private var tools: some View {
        Section(keyboardString("工具栏顺序")) {
            ForEach(settings.toolbar, id: \.self) { id in
                let tool = KeyboardTool(id)
                Label(tool.name, systemImage: tool.image)
            }.onMove { source, target in settings.toolbar.move(fromOffsets: source, toOffset: target) }
            EditButton()
        }
        Section(keyboardString("方案开关")) {
            ForEach(settings.options, id: \.self) { name in
                let title = SchemaOptions.title(name)
                VStack(alignment: .leading) {
                    if title != name { Text(title) }
                    Text(verbatim: name).font(.callout.monospaced()).foregroundStyle(.secondary).textSelection(.enabled)
                }
            }
            .onDelete { offsets in settings.options.remove(atOffsets: offsets) }
            HStack {
                TextField(keyboardString("选项名"), text: $option)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                Button(keyboardString("添加")) {
                    settings.options.append(option)
                    option = ""
                }.disabled(settings.options.contains(option) || option.wholeMatch(of: /[a-zA-Z0-9_]{1,64}/) == nil)
            }
        }
    }

    private enum StepUnit { case points, percent, milliseconds, count }

    private func step(_ name: String, _ value: Binding<Int>, _ range: ClosedRange<Int>,
                      by amount: Int = 1, unit: StepUnit = .points) -> some View {
        Stepper(value: value, in: range, step: amount) {
            LabeledContent(name) {
                let number = value.wrappedValue
                switch unit {
                case .points:
                    Text("\(number) pt", comment: "Keyboard spacing or type size in points")
                case .percent:
                    Text(Double(number) / 100, format: .percent)
                case .milliseconds:
                    Text(Measurement(value: Double(number), unit: UnitDuration.milliseconds),
                         format: .measurement(width: .abbreviated, usage: .asProvided))
                case .count:
                    Text(number, format: .number)
                }
            }
            .monospacedDigit()
        }
    }

    private func updateEmoji() async {
        defer { downloading = false }
        do {
            let url = URL(string: "https://www.unicode.org/Public/emoji/latest/emoji-test.txt")!
            let (bytes, response) = try await URLSession.shared.bytes(from: url)
            guard (response as? HTTPURLResponse)?.statusCode == 200,
                  response.url?.scheme == "https", response.url?.host == url.host,
                  response.expectedContentLength <= EmojiRelease.limit else { throw URLError(.badServerResponse) }
            var data = Data()
            for try await byte in bytes {
                guard data.count < EmojiRelease.limit else { throw URLError(.dataLengthExceedsMaximum) }
                data.append(byte)
            }
            guard let catalog = KeyboardCatalog.bundled, let next = EmojiRelease(data: data, catalog: catalog),
                  next.version.compare(version, options: .numeric) != .orderedAscending else { throw URLError(.cannotParseResponse) }
            try FileManager.default.createDirectory(at: KeyboardStorage.sharedRoot, withIntermediateDirectories: true)
            try data.write(to: EmojiRelease.url, options: .atomic)
            version = next.version
            message = keyboardString("表情清单已是最新。")
        } catch { message = keyboardString("更新失败，保留现有清单。") }
    }
}
