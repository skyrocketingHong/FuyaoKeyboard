// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI

enum KeyboardProduct {
    static let name = Bundle.main.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String
        ?? String(localized: "Fuyao Keyboard")
}

struct SetupGuide: View {
    @AppStorage(InterfaceLanguage.key, store: InterfaceLanguage.preferences) private var language = InterfaceLanguage.system
    @State private var sample = ""
    @State private var hasSchemes = false
    @Environment(\.scenePhase) private var phase
    @Environment(\.dynamicTypeSize) private var typeSize
    @FocusState private var tryingKeyboard: Bool

    var body: some View {
        Form {
            Section {
                #if os(macOS)
                MacProductHeader { readiness }
                MacSourceGuide()
                #else
                identity
                #endif
                Picker(selection: $language) {
                    Text("跟随系统").tag(InterfaceLanguage.system)
                    Text("language.zh-Hans").tag(InterfaceLanguage.simplifiedChinese)
                    Text("language.en").tag(InterfaceLanguage.english)
                } label: {
                    Label("界面语言", systemImage: "globe")
                }
                .pickerStyle(.menu)
            }
            Section {
                if hasSchemes {
                    NavigationLink { SchemeSettings() } label: { Label("管理输入方案", systemImage: "character.bubble") }
                } else {
                    NavigationLink { SchemeSettings() } label: { Label("下载 FuyaoRime", systemImage: "arrow.down.circle") }
                    NavigationLink { SchemeSettings(initialImport: .zip) } label: {
                        Label("导入本地 ZIP", systemImage: "doc.zipper")
                    }
                    NavigationLink { SchemeSettings(initialImport: .folder) } label: {
                        Label("导入本地文件夹", systemImage: "folder")
                    }
                }
                NavigationLink { BackupSettings(root: KeyboardStorage.sharedRoot, restoring: true) } label: {
                    Label("从备份恢复", systemImage: "arrow.counterclockwise")
                }
            } header: {
                #if os(macOS)
                Text("输入方案")
                #endif
            } footer: {
                #if os(macOS)
                Text("备份可恢复个人数据和词库快照。输入方案和模型需另行安装。")
                #else
                Text("备份可恢复所选的词库快照、学习记录、个人词库、常用语与剪贴板历史。输入方案和模型需另行安装。")
                #endif
            }
            #if os(iOS)
            Section {
                NavigationLink {
                    ModelSettings().navigationTitle("文字预测").formStyle(.grouped)
                } label: {
                    Label("选择输入模式与导入自研模型", systemImage: "cpu")
                }
            }
            Section("启用键盘") {
                Text("在系统设置中依次打开“通用”“键盘”“键盘”“添加新键盘”，选择“\(KeyboardProduct.name)”。输入时长按地球键切换。")
                Link(destination: URL(string: UIApplication.openSettingsURLString)!) {
                    Label("打开应用设置", systemImage: "gearshape")
                }
                DisclosureGroup("完全访问与安全输入") {
                    Text("无需完全访问即可打字。完全访问允许键盘更新共享记录和使用剪贴板，请按需开启。系统可在安全输入框或电话键盘中接管输入。")
                        .foregroundStyle(.secondary)
                }
            }
            #endif
            Section("试输入") {
                #if os(macOS)
                // Keep the field in place when a composition starts or commits.
                HStack(alignment: .firstTextBaseline) {
                    sampleField.font(.title3).textFieldStyle(.plain)
                    Button("清空试输入", systemImage: "xmark.circle.fill") {
                        sample = ""
                        tryingKeyboard = true
                    }
                    .labelStyle(.iconOnly).buttonStyle(.borderless).help("清空试输入")
                    .disabled(sample.isEmpty)
                }
                .padding(.vertical, 4)
                #else
                sampleField
                if !sample.isEmpty {
                    Button("清空试输入", systemImage: "xmark.circle") { sample = "" }
                }
                #endif
            }
            Section {
                DisclosureGroup("系统听写") {
                    #if os(iOS)
                    Text("在系统键盘设置中启用听写，使用系统提供的麦克风键。键盘扩展不录音。")
                    #else
                    Text("在系统设置的键盘面板中开启听写并设置快捷键。")
                    #endif
                }
            }
        }
        .onAppear { refresh() }
        .onChange(of: phase) { if phase == .active { refresh() } }
        #if os(iOS)
        .scrollDismissesKeyboard(.interactively)
        .toolbar {
            ToolbarItem(placement: .keyboard) {
                Button("完成") { tryingKeyboard = false }
            }
            .hidden(!tryingKeyboard)
        }
        #endif
    }

    private var sampleField: some View {
        TextField("在这里试试键盘", text: $sample, axis: .vertical)
            .focused($tryingKeyboard)
            .lineLimit(2...6)
            .privacySensitive()
    }

    private func refresh() {
        hasSchemes = SchemeStore.shared.active?.schemas.isEmpty == false
    }

    @ViewBuilder private var readiness: some View {
        if hasSchemes {
            Label("输入方案已就绪", systemImage: "checkmark.circle.fill")
                .foregroundStyle(.secondary)
        } else {
            Text("中文输入需要先部署方案。未安装方案时仍可输入英文。")
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    #if os(iOS)
    private var identity: some View {
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 12))
            : AnyLayout(HStackLayout(alignment: .center, spacing: 16))
        return layout {
            productIcon
                .frame(width: 68, height: 68)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 5) {
                Text(verbatim: KeyboardProduct.name)
                    .font(.title2.weight(.semibold))
                    .fixedSize(horizontal: false, vertical: true)
                readiness
            }
        }
        .padding(.vertical, 6)
    }

    @ContentBuilder private var productIcon: some View {
        if let icons = Bundle.main.object(forInfoDictionaryKey: "CFBundleIcons") as? [String: Any],
           let primary = icons["CFBundlePrimaryIcon"] as? [String: Any],
           let names = primary["CFBundleIconFiles"] as? [String],
           let name = names.last, let icon = UIImage(named: name) {
            Image(uiImage: icon).resizable().scaledToFit().clipShape(.rect(cornerRadius: 15))
        } else {
            Image(systemName: "keyboard").resizable().scaledToFit().foregroundStyle(.tint)
        }
    }
    #endif
}
