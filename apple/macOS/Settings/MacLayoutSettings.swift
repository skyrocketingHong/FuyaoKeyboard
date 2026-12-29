import Carbon
import KeyboardCore
import SwiftUI
import UniformTypeIdentifiers

struct MacSourceGuide: View {
    @State private var choosing = false
    @State private var status: OSStatus?
    var body: some View {
        Text("将 FuyaoInputMethod.app 放入个人或系统资源库的 Input Methods 文件夹，注册后在系统设置的键盘面板中添加输入源。注册不会自动切换输入法。")
        Text(verbatim: "~/Library/Input Methods/\n/Library/Input Methods/").font(.body.monospaced()).textSelection(.enabled)
        Button("选择并注册输入法…") { choosing = true }
            .fileImporter(isPresented: $choosing, allowedContentTypes: [.applicationBundle]) { result in
                guard case let .success(url) = result else { return }
                let access = url.startAccessingSecurityScopedResource()
                defer { if access { url.stopAccessingSecurityScopedResource() } }
                guard let id = Bundle.main.bundleIdentifier, Bundle(url: url)?.bundleIdentifier == id + ".inputmethod" else {
                    status = OSStatus(paramErr)
                    return
                }
                status = TISRegisterInputSource(url as CFURL)
            }
        if let status {
            if status == OSStatus(noErr) { Text("注册完成，请在系统设置中添加输入源。") }
            else { Text("注册失败，请检查输入法版本和路径。").foregroundStyle(.red) }
        }
        Link("打开键盘设置", destination: URL(string: "x-apple.systempreferences:com.apple.Keyboard-Settings.extension")!)
    }
}

struct MacLayoutSettings: View {
    @AppStorage("verticalCandidates", store: KeyboardStorage.defaults) private var vertical = false
    @AppStorage("hideComments", store: KeyboardStorage.defaults) private var hide = false
    @AppStorage("hidePreedit", store: KeyboardStorage.defaults) private var hideCode = false
    @AppStorage("rememberPerApp", store: KeyboardStorage.defaults) private var remember = false
    @AppStorage("languageKey", store: KeyboardStorage.defaults) private var language = "j"
    @AppStorage("panelKey", store: KeyboardStorage.defaults) private var panel = "k"

    var body: some View {
        Form {
            Section("候选窗口") {
                Toggle("纵向排列", isOn: $vertical)
                Toggle("隐藏编码", isOn: $hideCode)
                Toggle("隐藏注释", isOn: $hide)
                Toggle("按应用记住方案和中英状态", isOn: $remember)
            }
            Section("快捷键") {
                shortcut("中英切换", $language, except: panel)
                shortcut("快捷面板", $panel, except: language)
                Text("数字按原候选页编号选词，空格确认首选。方向键移动，Page Up 和 Page Down 翻页。")
            }
        }
    }

    private func shortcut(_ title: LocalizedStringKey, _ key: Binding<String>, except: String) -> some View {
        Picker(title, selection: key) {
            ForEach(Array("hjklmnbv").map(String.init).filter { $0 != except }, id: \.self) { letter in
                Text(verbatim: "⌃⌥" + letter.uppercased()).tag(letter)
            }
        }
    }
}
