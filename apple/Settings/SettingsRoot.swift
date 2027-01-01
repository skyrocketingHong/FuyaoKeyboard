import KeyboardCore
import SwiftUI

private enum Category: String, Identifiable, CaseIterable {
    case guide, schemes
    #if os(macOS)
    case model, layout, typing, sources
    #else
    case layout, model, learning
    #endif
    case clips, backup, privacy, diagnostics

    var id: Self { self }

    var label: LocalizedStringResource {
        switch self {
        case .guide: "开始使用"
        case .schemes: "输入方案"
        #if os(macOS)
        case .layout: "键盘外观"
        case .typing: "输入与快捷键"
        case .sources: "输入法切换与提示"
        case .model: "输入模型"
        #else
        case .layout: "布局与手势"
        case .model: "文字预测"
        case .learning: "个人学习"
        #endif
        case .clips: "剪贴板与常用语"
        case .backup: "备份与同步"
        case .privacy: "隐私"
        case .diagnostics: "诊断与关于"
        }
    }

    var symbol: String {
        switch self {
        case .guide: "keyboard"
        #if os(macOS)
        case .schemes: "character.book.closed"
        case .layout: "paintpalette"
        case .typing: "command"
        case .sources: "keyboard.lock"
        case .model: "brain"
        #else
        case .schemes: "character.bubble"
        case .layout: "hand.tap"
        case .model: "text.cursor"
        case .learning: "book"
        #endif
        case .clips: "list.clipboard"
        case .backup: "arrow.triangle.2.circlepath"
        case .privacy: "hand.raised"
        case .diagnostics: "info.circle"
        }
    }

    var searchTerms: [LocalizedStringResource] {
        switch self {
        case .guide: ["界面语言", "language.zh-Hans", "language.en", "跟随系统", "启用键盘", "试输入", "系统听写"]
        case .schemes: ["输入语言", "默认方案", "编辑配置", "下载或更新 FuyaoRime", "导入本地 ZIP", "导入本地文件夹"]
        case .clips: ["剪贴板历史", "常用语", "分词"]
        case .backup: ["从备份恢复", "多设备同步", "恢复口令", "导出数据", "HTTPS WebDAV", "共享目录"]
        #if os(macOS)
        case .layout: ["候选窗口", "候选预览", "archive.Themes", "纵向排列", "紧凑横排", "分页横排", "隐藏编码", "隐藏注释"]
            + CandidatePreview.Example.allCases.map(\.title)
        case .sources: ["锁定输入法", "应用规则", "输入法图标", "显示输入法提示", "默认输入法"]
        case .typing: ["中英切换", "单按 Shift 切换中英文", "快捷面板", "按应用记住方案和中英状态", "智能转换候选", "转换工具",
                       "按序号选词", "展开候选", "收起候选", "翻页", "移动组字光标", "展开后浏览", "下一项筛选", "Tab"]
        case .model: ["输入模式", "文字预测", "Apple Intelligence", "本地小模型", "传统输入", "智能输入",
                      "混合增强", "全拼万象模型", "自研模型", "导入模型或动态词库…", "导入万象模型…",
                      "Core ML", "最近实际模式", "个人学习", "个性化学习", "个人词库", "训练个人模型",
                      "纠错记录", "清除学习数据", "空闲时自动训练", "测试本机预测速度"]
        case .privacy: ["远程输入兼容", "停用键盘剪贴板", "键盘剪贴板", "钥匙串", "个人数据"]
        case .diagnostics: ["产品版本", "构建号", "开源许可"]
        #else
        case .layout: ["长按延迟", "按词滑动删除", "按键气泡", "符号与表情", "按键音", "触感反馈", "工具栏顺序", "划动符号", "导入补字字体", "分隔键盘"]
        case .model: ["Apple Intelligence", "本地小模型", "传统输入", "智能输入", "混合增强", "全拼万象模型", "Core ML", "导入模型或动态词库…"]
        case .learning: ["个人词库", "训练个人模型", "纠错记录", "清除学习数据"]
        case .privacy: ["远程输入兼容", "停用键盘剪贴板", "个性化学习"]
        case .diagnostics: ["产品版本", "构建号", "开源许可", "最近实际模式"]
        #endif
        }
    }

    func matches(_ query: String, locale: Locale) -> Bool {
        guard !query.isEmpty else { return true }
        #if os(macOS)
        if self == .layout, CandidateStyle.Group.matching(query, locale: locale) != nil { return true }
        #endif
        return ([label] + searchTerms).contains { item in
            var term = item
            term.locale = locale
            return String(localized: term).localizedStandardContains(query)
        }
    }

    @MainActor @ViewBuilder func page(search: String) -> some View {
        switch self {
        case .guide: SetupGuide()
        case .schemes: SchemeSettings()
        case .model: ModelSettings()
        #if os(macOS)
        case .layout: MacLayoutSettings(search: search)
        case .typing: MacTypingSettings()
        case .sources: MacSourceSettings()
        #else
        case .layout: MobileLayoutSettings()
        case .learning: LearningSettings()
        #endif
        case .clips: ClipboardSettings(root: KeyboardStorage.sharedRoot)
        case .backup: BackupSettings(root: KeyboardStorage.sharedRoot)
        case .privacy: PrivacySettings()
        case .diagnostics: Diagnostics()
        }
    }

    @MainActor func detail(language: InterfaceLanguage, search: String) -> some View {
        page(search: search).navigationTitle(Text(verbatim: language.resolve(label)))
            .formStyle(.grouped)
    }
}

struct SettingsRoot: View {
    @SceneStorage("settings.category") private var selection: Category?
    @State private var column = NavigationSplitViewColumn.sidebar
    @State private var query = ""
    @Environment(\.locale) private var systemLocale
    @AppStorage(InterfaceLanguage.key, store: InterfaceLanguage.preferences) private var language = InterfaceLanguage.system
    private var locale: Locale { language.locale(following: systemLocale) }
    #if os(iOS)
    @AppStorage("didGuide") private var didGuide = false
    @Environment(\.horizontalSizeClass) private var size
    #else
    @AppStorage("requestedInputMode", store: KeyboardStorage.defaults) private var requestedMode = ""
    @AppStorage("requestedSourceSettings", store: KeyboardStorage.defaults) private var requestedSources = false
    @FocusState private var searchFocused: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    var preferencesWindow = false
    #endif

    var body: some View {
        NavigationSplitView(preferredCompactColumn: $column) {
            sidebar
                .navigationTitle(KeyboardProduct.name)
                .navigationSplitViewColumnWidth(min: 205, ideal: 245, max: 340)
        } detail: {
            NavigationStack { (selection ?? .guide).detail(language: language, search: query) }
                .id(selection)
        }
        #if os(macOS)
        .onSubmit(of: .search) {
            let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !term.isEmpty, let first = Category.allCases.first(where: { $0.matches(term, locale: locale) }) else { return }
            selection = first
        }
        #endif
        .searchable(text: $query, placement: .sidebar, prompt: "搜索设置")
        #if os(macOS)
        .searchFocused($searchFocused)
        .focusedSceneValue(\.findKeyboardSetting, $searchFocused)
        #endif
        .environment(\.locale, locale)
        .modifier(PersonalTrainingLifecycle())
        #if os(macOS)
        .onChange(of: requestedSources) {
            if requestedSources { openSources() }
        }
        .onChange(of: requestedMode) {
            guard !requestedMode.isEmpty else { return }
            query = ""
            selection = .model
        }
        #endif
        .onAppear {
            #if os(iOS)
            if !didGuide {
                selection = .guide
                didGuide = true
            } else if size == .regular && selection == nil {
                selection = .guide
            }
            if selection != nil { column = .detail }
            #else
            if requestedSources { openSources() }
            else if !requestedMode.isEmpty { selection = .model }
            else if selection == nil { selection = preferencesWindow ? .layout : .guide }
            #endif
        }
    }

    #if os(macOS)
    private func openSources() {
        query = ""
        selection = .sources
        requestedSources = false
    }
    #endif

    private var sidebar: some View {
        let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let guide = Category.guide.matches(term, locale: locale)
        #if os(macOS)
        let input = [Category.schemes, .model].filter { $0.matches(term, locale: locale) }
        let keyboard = [Category.layout, .typing, .sources, .clips].filter { $0.matches(term, locale: locale) }
        let tools = [Category.backup, .privacy, .diagnostics].filter { $0.matches(term, locale: locale) }
        let empty = !guide && input.isEmpty && keyboard.isEmpty && tools.isEmpty
        #else
        let input = [Category.schemes, .layout, .model, .learning].filter { $0.matches(term, locale: locale) }
        let personal = [Category.clips, .backup, .privacy].filter { $0.matches(term, locale: locale) }
        let about = Category.diagnostics.matches(term, locale: locale)
        let empty = !guide && input.isEmpty && personal.isEmpty && !about
        #endif
        return List(selection: $selection) {
            if guide { Section { row(.guide) } }
            #if os(macOS)
            if !input.isEmpty {
                Section("输入与模型") { ForEach(input) { row($0) } }
            }
            if !keyboard.isEmpty {
                Section("键盘") { ForEach(keyboard) { row($0) } }
            }
            if !tools.isEmpty {
                Section("数据与工具") { ForEach(tools) { row($0) } }
            }
            #else
            if !input.isEmpty {
                Section("输入与学习") { ForEach(input) { row($0) } }
            }
            if !personal.isEmpty {
                Section("数据与隐私") { ForEach(personal) { row($0) } }
            }
            if about { Section { row(.diagnostics) } }
            #endif
        }
        #if os(macOS)
        .listStyle(.sidebar)
        .environment(\.defaultMinListRowHeight, 30)
        #endif
        .overlay {
            if empty { ContentUnavailableView.search(text: term) }
        }
    }

    private func row(_ item: Category) -> some View {
        NavigationLink(value: item) {
            #if os(macOS)
            Label {
                Text(item.label)
            } icon: {
                Group {
                    if item == .sources { Image.inputSourceLock(filled: selection == .sources) }
                    else { Image(systemName: item.symbol) }
                }
                .symbolRenderingMode(.monochrome)
                .symbolVariant(selection == item ? .fill : .none)
                .contentTransition(reduceMotion ? .identity : .symbolEffect(.replace))
                .accessibilityHidden(true)
            }
            #else
            Label(item.label, systemImage: item.symbol)
            #endif
        }
        .tag(item)
    }
}

#if os(macOS)
private struct MacTypingSettings: View {
    @AppStorage(CandidateStyle.key, store: KeyboardStorage.defaults) private var styleData = Data()
    @AppStorage("rememberPerApp", store: KeyboardStorage.defaults) private var remember = false
    @AppStorage("disableSmartConversion", store: KeyboardStorage.defaults) private var noConversion = false
    @AppStorage("languageKey", store: KeyboardStorage.defaults) private var language = "j"
    @AppStorage(ShiftKeyTap.preference, store: KeyboardStorage.defaults) private var shift = true
    @AppStorage("panelKey", store: KeyboardStorage.defaults) private var panel = "k"
    @AppStorage("conversionKey", store: KeyboardStorage.defaults) private var conversion = "t"

    var body: some View {
        Form {
            Section {
                Toggle("按应用记住方案和中英状态", isOn: $remember)
                Toggle("智能转换候选", isOn: Binding(get: { !noConversion }, set: { noConversion = !$0 }))
            }
            Section {
                Toggle("单按 Shift 切换中英文", isOn: $shift)
                shortcut("中英切换", $language, except: [panel, conversion])
                shortcut("快捷面板", $panel, except: [language, conversion])
                shortcut("转换工具", $conversion, except: [language, panel])
            } header: {
                Text("快捷键")
            } footer: {
                if shift { Text("单按左侧或右侧 Shift，在松开时切换。长按、组合键、组字和转换期间不切换。") }
            }
            Section {
                keyGuide("按序号选词", "1–9, 0")
                if CandidateStyle.load(styleData).window == .fuyao {
                    keyGuide("选择上一个或下一个词", "↑ / ↓")
                    keyGuide("移动组字光标", "← / →")
                    keyGuide("展开候选", "⌥↓")
                    keyGuide("收起候选", "⌥↑ / Esc")
                } else {
                    keyGuide("在系统候选窗中移动", "← ↑ ↓ →")
                    keyGuide("确认选词", "↩")
                }
                keyGuide("翻页", "Page Up / Page Down")
            } header: {
                Text("选词")
            } footer: {
                Text("按空格确认选词。上屏后的联想词也用空格确认，其他操作会取消联想。T9 的数字键用于输入。")
            }
            Section {
                keyGuide("下一项筛选", "Tab")
                keyGuide("上一项筛选", "⇧Tab")
                keyGuide("上一行", "− / [")
                keyGuide("下一行", "= / ]")
            } header: {
                Text("扶摇候选窗展开后")
            } footer: {
                Text("显示筛选栏时可用 Tab 切换筛选方式。T9 保留原方案的换行按键。")
            }
        }
    }

    private func keyGuide(_ title: LocalizedStringKey, _ keys: String) -> some View {
        LabeledContent {
            Text(verbatim: keys).monospacedDigit().foregroundStyle(.secondary)
        } label: { Text(title) }
    }

    private func shortcut(_ title: LocalizedStringKey, _ key: Binding<String>, except: [String]) -> some View {
        Picker(title, selection: key) {
            ForEach(Array("hjklmnbvt").map(String.init).filter { !except.contains($0) }, id: \.self) { letter in
                Text(verbatim: "⌃⌥" + letter.uppercased()).tag(letter)
            }
        }
    }
}
#endif

private struct PrivacySettings: View {
    @AppStorage("remoteInput", store: KeyboardStorage.defaults) private var remote = false
    @AppStorage("disableClipboard", store: KeyboardStorage.defaults) private var clipsOff = false
    #if os(iOS)
    @AppStorage("personalLearning", store: KeyboardStorage.defaults) private var learning = false
    #endif
    var body: some View {
        Form {
            Section {
                #if os(macOS)
                Toggle(isOn: $remote) { Label("远程输入兼容", systemImage: "rectangle.connected.to.line.below") }
                Toggle(isOn: Binding(get: { !remote && !clipsOff }, set: { clipsOff = !$0 })) {
                    Label("键盘剪贴板", systemImage: "list.clipboard")
                }
                .disabled(remote)
                #else
                Toggle("远程输入兼容", isOn: $remote)
                Toggle("停用键盘剪贴板", isOn: $clipsOff)
                Toggle("个性化学习", isOn: $learning)
                #endif
            } footer: {
                #if os(macOS)
                Text("远程输入兼容模式不会读取宿主前文、学习或访问剪贴板。可在“输入模型”的“个人学习”中管理学习记录。")
                #else
                Text("远程输入兼容模式不会读取宿主前文、学习或访问剪贴板。关闭学习后保留原有记录，可在个人学习中清除。")
                #endif
            }
            #if os(macOS)
            Section("个人数据") {
                NavigationLink {
                    LearningSettings().navigationTitle("个人学习").formStyle(.grouped)
                } label: { Label("个人学习", systemImage: "book") }
                NavigationLink { SyncSettings(root: KeyboardStorage.sharedRoot) } label: {
                    Label("多设备同步", systemImage: "arrow.triangle.2.circlepath")
                }
            }
            Section {
                DisclosureGroup("钥匙串") {
                    Text("个人数据密钥和同步凭据保存在本机钥匙串。若需要重新授权，请在输入法菜单、个人学习或多设备同步中操作。")
                        .fixedSize(horizontal: false, vertical: true)
                }
                DisclosureGroup("数据使用") { dataUse }
            }
            #else
            Section("数据使用") { dataUse }
            #endif
        }
    }

    @ViewBuilder private var dataUse: some View {
        Text("文字预测只在本机运行。键盘不联网，方案更新和已启用的同步由管理应用执行。系统听写遵循系统隐私设置。")
        Text("敏感剪贴板内容默认遮罩，不能分词或存为常用语。诊断只显示版本、模型状态和性能数据。")
    }
}

private struct Diagnostics: View {
    private let info = Bundle.main.infoDictionary ?? [:]
    var body: some View {
        Form {
            Section {
                #if os(macOS)
                MacProductHeader {
                    let version = info["CFBundleShortVersionString"] as? String ?? "—"
                    let build = info["FuyaoBuildTrain"] as? String ?? "—"
                    Text("版本 \(version)（\(build)）")
                        .monospacedDigit().textSelection(.enabled).foregroundStyle(.secondary)
                }
                #else
                LabeledContent("产品版本", value: info["CFBundleShortVersionString"] as? String ?? "—")
                    .textSelection(.enabled)
                LabeledContent("构建号") {
                    Text(verbatim: info["FuyaoBuildTrain"] as? String ?? "—").monospaced().textSelection(.enabled)
                }
                #endif
                LabeledContent("系统", value: ProcessInfo.processInfo.operatingSystemVersionString)
                    .textSelection(.enabled)
                LabeledContent("已部署方案") { Text(SchemeStore.shared.active?.schemas.count ?? 0, format: .number) }
                #if os(iOS)
                PredictionStatus()
                #endif
            } header: {
                #if os(iOS)
                Text(verbatim: KeyboardProduct.name)
                #endif
            }
            Section("开源许可") {
                LicenseLink("ZIPFoundation", file: "ZIPFoundation")
                LicenseLink("汉字数据许可", file: "cjk_notices")
                LicenseLink("表情数据许可", file: "emoji_licenses")
                #if os(iOS)
                projectLinks
                #endif
            }
            #if os(macOS)
            Section("项目主页") { projectLinks }
            #endif
        }
    }

    @ViewBuilder private var projectLinks: some View {
        ForEach(["skyrocketingHong/FuyaoKeyboard", "rime/librime"], id: \.self) { path in
            if let url = URL(string: "https://github.com/" + path) {
                Link(destination: url) {
                    HStack {
                        Text(verbatim: url.lastPathComponent)
                        #if os(macOS)
                        Spacer()
                        Image(systemName: "arrow.up.right").accessibilityHidden(true)
                        #endif
                    }
                }
            }
        }
    }
}
