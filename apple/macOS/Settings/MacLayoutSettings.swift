import KeyboardCore
import SwiftUI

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
