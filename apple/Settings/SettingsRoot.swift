import KeyboardCore
import SwiftUI

private enum Category: String, Identifiable {
    case guide, schemes, layout, model, learning, clips, backup, privacy, diagnostics

    var id: Self { self }

    var label: LocalizedStringResource {
        switch self {
        case .guide: "开始使用"
        case .schemes: "输入方案"
        case .layout:
            #if os(iOS)
            "布局与手势"
            #else
            "候选与快捷键"
            #endif
        case .model: "文字预测"
        case .learning: "个人学习"
        case .clips: "剪贴板与常用语"
        case .backup: "备份与同步"
        case .privacy: "隐私"
        case .diagnostics: "诊断与关于"
        }
    }

    var symbol: String {
        switch self {
        case .guide: "keyboard"
        case .schemes: "character.bubble"
        case .layout: "hand.tap"
        case .model: "text.cursor"
        case .learning: "book"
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
        case .layout:
            #if os(iOS)
            ["长按延迟", "按词滑动删除", "按键气泡", "符号与表情", "按键音", "触感反馈", "工具栏顺序", "划动符号", "导入补字字体", "分隔键盘"]
            #else
            ["候选窗口", "中英切换", "快捷面板", "按应用记住方案和中英状态"]
            #endif
        case .model: ["Apple Intelligence", "本地小模型", "传统输入", "智能输入", "混合增强", "全拼万象模型", "导入 Core ML 模型包…"]
        case .learning: ["个人词库", "训练个人模型", "纠错记录", "清除学习数据"]
        case .clips: ["剪贴板历史", "常用语", "分词"]
        case .backup: ["从备份恢复", "多设备同步", "恢复口令", "导出数据", "HTTPS WebDAV", "共享目录"]
        case .privacy: ["远程输入兼容", "停用键盘剪贴板", "个性化学习"]
        case .diagnostics: ["产品版本", "构建号", "开源许可", "最近实际模式"]
        }
    }

    func matches(_ query: String, locale: Locale) -> Bool {
        guard !query.isEmpty else { return true }
        return ([label] + searchTerms).contains { item in
            var term = item
            term.locale = locale
            return String(localized: term).localizedStandardContains(query)
        }
    }

    @MainActor @ContentBuilder var page: some View {
        switch self {
        case .guide: SetupGuide()
        case .schemes: SchemeSettings()
        case .layout:
            #if os(iOS)
            MobileLayoutSettings()
            #else
            MacLayoutSettings()
            #endif
        case .model: ModelSettings()
        case .learning: LearningSettings()
        case .clips: ClipboardSettings(root: KeyboardStorage.sharedRoot)
        case .backup: BackupSettings(root: KeyboardStorage.sharedRoot)
        case .privacy: PrivacySettings()
        case .diagnostics: Diagnostics()
        }
    }

    @MainActor var detail: some View {
        page.navigationTitle(Text(label))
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
    var preferencesWindow = false
    #endif

    var body: some View {
        NavigationSplitView(preferredCompactColumn: $column) {
            sidebar
                .navigationTitle(KeyboardProduct.name)
                .navigationSplitViewColumnWidth(min: 205, ideal: 245, max: 340)
        } detail: {
            NavigationStack { (selection ?? .guide).detail }
                .id(selection)
        }
        .searchable(text: $query, placement: .sidebar, prompt: "搜索设置")
        .environment(\.locale, locale)
        .modifier(PersonalTrainingLifecycle())
        #if os(macOS)
        .onChange(of: requestedMode) { if !requestedMode.isEmpty { selection = .model } }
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
            if !requestedMode.isEmpty { selection = .model }
            else if selection == nil { selection = preferencesWindow ? .layout : .guide }
            #endif
        }
    }

    private var sidebar: some View {
        let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let guide = Category.guide.matches(term, locale: locale)
        let input = [Category.schemes, .layout, .model, .learning].filter { $0.matches(term, locale: locale) }
        let personal = [Category.clips, .backup, .privacy].filter { $0.matches(term, locale: locale) }
        let about = Category.diagnostics.matches(term, locale: locale)
        return List(selection: $selection) {
            if guide { Section { row(.guide) } }
            if !input.isEmpty {
                Section("输入与学习") { ForEach(input) { row($0) } }
            }
            if !personal.isEmpty {
                Section("数据与隐私") { ForEach(personal) { row($0) } }
            }
            if about { Section { row(.diagnostics) } }
        }
        .overlay {
            if !guide && input.isEmpty && personal.isEmpty && !about { ContentUnavailableView.search(text: term) }
        }
    }

    private func row(_ item: Category) -> some View {
        NavigationLink(value: item) {
            Label(item.label, systemImage: item.symbol)
        }
        .tag(item)
    }
}

private struct PrivacySettings: View {
    @AppStorage("remoteInput", store: KeyboardStorage.defaults) private var remote = false
    @AppStorage("disableClipboard", store: KeyboardStorage.defaults) private var clipsOff = false
    @AppStorage("personalLearning", store: KeyboardStorage.defaults) private var learning = false
    var body: some View {
        Form {
            Section {
                Toggle("远程输入兼容", isOn: $remote)
                Toggle("停用键盘剪贴板", isOn: $clipsOff)
                Toggle("个性化学习", isOn: $learning)
            } footer: {
                Text("远程输入兼容模式不会读取宿主前文、学习或访问剪贴板。关闭学习后保留原有记录，可在个人学习中清除。")
            }
            Section("数据使用") {
                Text("文字预测只在本机运行。键盘不联网，方案更新和已启用的同步由管理应用执行。系统听写遵循系统隐私设置。")
                Text("敏感剪贴板内容默认遮罩，不能分词或存为常用语。诊断只显示版本、模型状态和性能数据。")
            }
        }
    }
}

private struct Diagnostics: View {
    private let info = Bundle.main.infoDictionary ?? [:]
    var body: some View {
        Form {
            Section(KeyboardProduct.name) {
                LabeledContent("产品版本", value: info["CFBundleShortVersionString"] as? String ?? "—")
                LabeledContent("构建号") {
                    Text(verbatim: info["FuyaoBuildTrain"] as? String ?? "—").monospaced().textSelection(.enabled)
                }
                LabeledContent("系统", value: ProcessInfo.processInfo.operatingSystemVersionString)
                LabeledContent("已部署方案") { Text(SchemeStore.shared.active?.schemas.count ?? 0, format: .number) }
                PredictionStatus()
            }
            Section("开源许可") {
                LicenseLink("ZIPFoundation", file: "ZIPFoundation")
                LicenseLink("汉字数据许可", file: "cjk_notices")
                LicenseLink("表情数据许可", file: "emoji_licenses")
                Link("FuyaoKeyboard", destination: URL(string: "https://github.com/skyrocketingHong/FuyaoKeyboard")!)
                Link("librime", destination: URL(string: "https://github.com/rime/librime")!)
            }
        }
    }
}
