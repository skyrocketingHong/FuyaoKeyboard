// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI

struct PredictionStatus: View {
    @AppStorage("actualMode", store: KeyboardStorage.defaults) private var actual = ""
    @AppStorage("modelReason", store: KeyboardStorage.defaults) private var reason = ""

    var body: some View {
        LabeledContent("最近实际模式") {
            if let mode = PredictionMode(rawValue: actual) { Text(mode.title) }
            else { Text("尚无记录") }
        }
        if !reason.isEmpty {
            Label {
                Text(explanation).fixedSize(horizontal: false, vertical: true)
            } icon: {
                Image(systemName: "info.circle")
            }
            .foregroundStyle(.secondary)
            .font(.callout)
        }
    }

    private var explanation: LocalizedStringResource {
        if reason.contains("lowMemory") { return "内存不足，已保留原候选。" }
        if reason.contains("noModel") { return "本地模型尚未安装。" }
        if reason.contains("timeout") { return "预测超时，已使用备用模式。" }
        if reason.contains("unsupported") { return "当前输入语言不受支持。" }
        if reason.contains("invalidOutput") { return "预测结果无效，已使用备用模式。" }
        return "模型当前不可用，已使用备用模式。"
    }
}
