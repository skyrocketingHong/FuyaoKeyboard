import KeyboardCore
import SwiftUI

struct MacLayoutSettings: View {
    @AppStorage("verticalCandidates", store: KeyboardStorage.defaults) private var vertical = false
    @AppStorage("hideComments", store: KeyboardStorage.defaults) private var hide = false
    @AppStorage("hidePreedit", store: KeyboardStorage.defaults) private var hideCode = false
    @AppStorage("rememberPerApp", store: KeyboardStorage.defaults) private var remember = false
    @AppStorage("languageKey", store: KeyboardStorage.defaults) private var language = "j"
    @AppStorage("panelKey", store: KeyboardStorage.defaults) private var panel = "k"

    @AppStorage("conversionKey", store: KeyboardStorage.defaults) private var conversion = "t"
    @State private var previewStyle = CandidatePreview.Style.system

    var body: some View {
        Form {
            Section("候选预览") {
                CandidatePreview(vertical: vertical, comments: !hide, spelling: !hideCode, style: previewStyle)
                    .frame(maxWidth: .infinity, alignment: .center)
                    .padding(.vertical, 6)
                Picker("预览外观", selection: $previewStyle) {
                    Text("跟随系统").tag(CandidatePreview.Style.system)
                    Text("浅色").tag(CandidatePreview.Style.light)
                    Text("深色").tag(CandidatePreview.Style.dark)
                }
                .pickerStyle(.segmented)
            }
            Section("候选窗口") {
                Toggle("纵向排列", isOn: $vertical)
                Toggle("隐藏编码", isOn: $hideCode)
                Toggle("隐藏注释", isOn: $hide)
                Toggle("按应用记住方案和中英状态", isOn: $remember)
            }
            Section("快捷键") {
                shortcut("中英切换", $language, except: [panel, conversion])
                shortcut("快捷面板", $panel, except: [language, conversion])
                shortcut("转换工具", $conversion, except: [language, panel])
                Text("数字键按原页编号选词。按上下键选择候选，空格确认高亮项。左右键移动光标，Page Up 和 Page Down 翻页。")
            }
        }
    }

    private func shortcut(_ title: LocalizedStringKey, _ key: Binding<String>, except: [String]) -> some View {
        Picker(title, selection: key) {
            ForEach(Array("hjklmnbvt").map(String.init).filter { !except.contains($0) }, id: \.self) { letter in
                Text(verbatim: "⌃⌥" + letter.uppercased()).tag(letter)
            }
        }
    }
}
