import KeyboardCore
import SwiftUI

struct MacLayoutSettings: View {
    @AppStorage("verticalCandidates", store: KeyboardStorage.defaults) private var vertical = false
    @AppStorage("hideComments", store: KeyboardStorage.defaults) private var hide = false
    @AppStorage("hidePreedit", store: KeyboardStorage.defaults) private var hideCode = false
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
            }
        }
    }
}
