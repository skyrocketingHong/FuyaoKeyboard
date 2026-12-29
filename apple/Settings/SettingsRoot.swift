import KeyboardCore
import SwiftUI

private enum Category: String, CaseIterable, Identifiable {
    case guide = "开始使用"
    case schemes = "输入方案"
    case layout = "键盘与操作"
    case model = "文字预测"
    case learning = "个人学习"
    case clips = "剪贴板与常用语"
    case backup = "备份与同步"
    case privacy = "隐私"
    case diagnostics = "诊断与关于"

    var id: Self { self }
    var label: LocalizedStringKey { LocalizedStringKey(rawValue) }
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

    @MainActor @ViewBuilder var page: some View {
        switch self {
        case .guide: Guide()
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
        page.navigationTitle(label)
            .formStyle(.grouped)
    }
}

struct SettingsRoot: View {
    @State private var selection: Category? = .guide
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var size
    @AppStorage("didGuide") private var didGuide = false
    @State private var path = [Category]()
    #endif

    var body: some View {
        #if os(iOS)
        if size == .compact {
            NavigationStack(path: $path) {
                List(Category.allCases) { item in
                    NavigationLink(value: item) { Label(item.label, systemImage: item.symbol) }
                }
                .navigationTitle("Fuyao Keyboard")
                .navigationDestination(for: Category.self) { $0.detail }
            }
            .onAppear {
                if !didGuide { path = [.guide]; didGuide = true }
            }
        } else { split }
        #else
        split
        #endif
    }

    private var split: some View {
        NavigationSplitView {
            List(Category.allCases, selection: $selection) { item in
                Label(item.label, systemImage: item.symbol).tag(item)
            }
            .navigationTitle("Fuyao Keyboard")
            .navigationSplitViewColumnWidth(min: 190, ideal: 220, max: 310)
        } detail: {
            NavigationStack { (selection ?? .guide).detail.id(selection) }
        }
    }
}

private struct Guide: View {
    @State private var sample = ""
    var body: some View {
        Form {
            Section {
                NavigationLink { SchemeSettings().navigationTitle("输入方案") } label: {
                    Label("选择并部署输入方案", systemImage: "character.bubble")
                }
                Text("中文输入需要先部署方案。未安装方案时仍可输入英文。")
            }
            Section("启用键盘") {
                #if os(iOS)
                Text("打开系统设置，依次选择通用、键盘、键盘、添加新键盘，然后选择 Fuyao Keyboard。输入时长按地球键切换。")
                Link("打开应用设置", destination: URL(string: UIApplication.openSettingsURLString)!)
                Text("无需完全访问即可打字。完全访问允许键盘更新共享记录和使用剪贴板，请按需开启。系统可在安全输入框或电话键盘中接管输入。")
                #else
                MacSourceGuide()
                #endif
            }
            Section("试输入") {
                TextField("在这里试试键盘", text: $sample, axis: .vertical).lineLimit(2...5)
                if !sample.isEmpty { Button("清空试输入") { sample = "" } }
            }
            Section("系统听写") {
                #if os(iOS)
                Text("在系统键盘设置中启用听写，使用系统提供的麦克风键。键盘扩展不录音。")
                #else
                Text("在系统设置的键盘面板中开启听写并设置快捷键。")
                #endif
            }
        }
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
    @AppStorage("actualMode", store: KeyboardStorage.defaults) private var mode = ""
    @AppStorage("modelReason", store: KeyboardStorage.defaults) private var reason = ""
    private let info = Bundle.main.infoDictionary ?? [:]
    var body: some View {
        Form {
            Section("Fuyao Keyboard") {
                LabeledContent("产品版本", value: info["CFBundleShortVersionString"] as? String ?? "—")
                LabeledContent("构建号", value: info["FuyaoBuildTrain"] as? String ?? "—")
                LabeledContent("系统", value: ProcessInfo.processInfo.operatingSystemVersionString)
                LabeledContent("已部署方案", value: String(SchemeStore.shared.active?.schemas.count ?? 0))
                LabeledContent("最近实际模式", value: mode.isEmpty ? "—" : NSLocalizedString(mode, comment: ""))
                if !reason.isEmpty { Text(reason).font(.body.monospaced()).textSelection(.enabled) }
            }
            Section("开源许可") {
                ForEach(["ZIPFoundation", "cjk_notices", "emoji_licenses"], id: \.self) { name in
                    if let url = Bundle.main.url(forResource: name, withExtension: "txt") {
                        NavigationLink(name) {
                            ScrollView { Text((try? String(contentsOf: url, encoding: .utf8)) ?? "").textSelection(.enabled).padding() }
                        }
                    }
                }
                Link("FuyaoKeyboard", destination: URL(string: "https://github.com/skyrocketingHong/FuyaoKeyboard")!)
                Link("librime", destination: URL(string: "https://github.com/rime/librime")!)
            }
        }
    }
}
