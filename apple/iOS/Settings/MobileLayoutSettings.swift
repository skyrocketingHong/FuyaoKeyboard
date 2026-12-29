// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI
import UniformTypeIdentifiers

struct MobileLayoutSettings: View {
    @State private var settings = LayoutPreferences.load(from: KeyboardStorage.defaults)
    @State private var english = false
    @State private var option = ""
    @State private var filePicker = false
    @State private var downloading = false
    @State private var message: LocalizedStringKey?
    @State private var hasFont = FileManager.default.fileExists(atPath: KeyboardFont.location.path)
    @State private var confirmRemoval = false
    @State private var version = EmojiRelease.builtinVersion
    @State private var previewStyle = UIUserInterfaceStyle.unspecified

    var body: some View {
        Form {
            Section {
                KeyboardPreview(preferences: settings, english: english, style: previewStyle)
                    .listRowInsets(EdgeInsets())
                    .listRowBackground(Color.clear)
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel("键盘预览")
                Picker("预览外观", selection: $previewStyle) {
                    Text("跟随系统").tag(UIUserInterfaceStyle.unspecified)
                    Text("浅色").tag(UIUserInterfaceStyle.light)
                    Text("深色").tag(UIUserInterfaceStyle.dark)
                }
                .pickerStyle(.segmented)
                Toggle("预览英文键盘", isOn: $english)
            } footer: {
                Text("点按、滑动或长按可查看按键动作。预览不会写入文字，实际键盘跟随输入框外观。")
            }
            layout
            gestures
            picker
            tools
        }
        .navigationTitle("布局与手势")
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
                message = "补字字体已更新。"
            } catch {
                message = "未导入。请选择 32 MiB 以内的有效字体文件。"
            }
        }
        .confirmationDialog("移除补字字体？", isPresented: $confirmRemoval) {
            Button("移除", role: .destructive) {
                do { try FileManager.default.removeItem(at: KeyboardFont.location); hasFont = false }
                catch { message = "移除失败。" }
            }
        }
        .task {
            version = await Task.detached {
                KeyboardCatalog.bundled.flatMap(EmojiRelease.installed)?.version ?? EmojiRelease.builtinVersion
            }.value
        }
    }

    @ViewBuilder private var layout: some View {
        Section("布局") {
            Toggle("显示中英键", isOn: $settings.languageKey)
            if settings.languageKey {
                Toggle("点按中英键轮换方案", isOn: $settings.languageCycles)
            }
            Toggle("在输入框显示预编辑", isOn: $settings.inlinePreedit)
            if UIDevice.current.userInterfaceIdiom == .pad {
                Toggle("左右分隔", isOn: $settings.split)
                if settings.split {
                    step("中央留白", $settings.splitGap, 4...40, unit: .percent)
                    step("左侧宽度", $settings.splitBias, 40...60, unit: .percent)
                }
            }
        }
    }

    @ViewBuilder private var gestures: some View {
        Section {
            Picker("划动符号", selection: $settings.swipe) {
                Text("丰富符号").tag(SwipeMode.rich)
                Text("上划").tag(SwipeMode.up)
                Text("下划").tag(SwipeMode.down)
                Text("关闭").tag(SwipeMode.off)
            }
            Toggle("符号标注", isOn: $settings.hints)
            if settings.hints {
                if settings.swipe != .rich {
                    Toggle("在底部标注", isOn: $settings.bottomHint)
                }
                step("副标字号", $settings.hintSize, 8...15)
            }
            step("普通划动距离", $settings.ordinaryDistance, 8...60)
            step("丰富符号划动距离", $settings.richDistance, 8...60)
            step("长按延迟", $settings.holdDelay, 150...1200, by: 25, unit: .milliseconds)
            Toggle("按键气泡", isOn: $settings.bubbles)
            Toggle("空格滑动移光标", isOn: $settings.moveCursor)
            Toggle("按词滑动删除", isOn: $settings.swipeDeleteByWord)
            Toggle("按键音", isOn: $settings.sound)
            Toggle("触感反馈", isOn: $settings.haptics)
        } header: {
            Text("滑动与反馈")
        } footer: {
            Text("从退格键向键盘内滑动，回滑可缩小范围，回到起点取消。松手后删除。关闭按词删除后，每格对应一个字符。")
        }
    }

    @ViewBuilder private var picker: some View {
        Section("符号与表情") {
            Picker("默认肤色", selection: $settings.tone) {
                ForEach(0...5, id: \.self) { index in Text(EmojiRelease.tinted("👍", tone: index)).tag(index) }
            }
            Toggle("隐藏不支持的表情", isOn: $settings.hideUnsupported)
            step("字号", $settings.pickerSize, 14...48)
            step("格宽", $settings.pickerWidth, 36...90)
            step("行数", $settings.pickerRows, 2...6, unit: .count)
            Button(hasFont ? LocalizedStringKey("更换补字字体") : "导入补字字体") {
                filePicker = true
            }
            if hasFont {
                Button("移除补字字体", role: .destructive) { confirmRemoval = true }
            }
            LabeledContent("Unicode 表情清单", value: version)
            Button {
                downloading = true
                Task { await updateEmoji() }
            } label: {
                HStack {
                    Text("检查并更新清单")
                    if downloading { ProgressView() }
                }
            }.disabled(downloading)
            if let message { Text(message).font(.footnote).foregroundStyle(.secondary) }
            LicenseLink("汉字数据许可", file: "cjk_notices")
            LicenseLink("表情数据许可", file: "emoji_licenses")
        }
    }

    @ViewBuilder private var tools: some View {
        Section("工具栏顺序") {
            ForEach(settings.toolbar, id: \.self) { id in
                let tool = KeyboardTool(id)
                Label(tool.name, systemImage: tool.image)
            }.onMove { source, target in settings.toolbar.move(fromOffsets: source, toOffset: target) }
            EditButton()
        }
        Section("方案开关") {
            ForEach(settings.options, id: \.self) { name in
                let title = SchemaOptions.title(name)
                VStack(alignment: .leading) {
                    if title != name { Text(title) }
                    Text(verbatim: name).font(.callout.monospaced()).foregroundStyle(.secondary).textSelection(.enabled)
                }
            }
            .onDelete { offsets in settings.options.remove(atOffsets: offsets) }
            HStack {
                TextField("选项名", text: $option)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                Button("添加") {
                    settings.options.append(option)
                    option = ""
                }.disabled(settings.options.contains(option) || option.wholeMatch(of: /[a-zA-Z0-9_]{1,64}/) == nil)
            }
        }
    }

    private enum StepUnit { case points, percent, milliseconds, count }

    private func step(_ name: LocalizedStringKey, _ value: Binding<Int>, _ range: ClosedRange<Int>,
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
            message = "表情清单已是最新。"
        } catch { message = "更新失败，保留现有清单。" }
    }
}
