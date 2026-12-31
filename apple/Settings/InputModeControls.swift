// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI

struct InputModeControls: View {
    @Binding var input: InputConfiguration

    var body: some View {
        Picker("输入模式", selection: $input.mode) {
            ForEach(InputMode.allCases, id: \.self) { option in
                #if os(macOS)
                Label { Text(option.title) } icon: { Image(systemName: MenuSymbol.mode(option)) }.tag(option)
                #else
                Text(option.title).tag(option)
                #endif
            }
        }
        if input.mode == .traditional || input.mode == .apple {
            Toggle("全拼使用万象模型", isOn: $input.optionalWanxiang)
        }
        Group {
            switch input.mode {
            case .traditional: Text("按 Rime 方案排序，关闭自研预测。")
            case .smart: Text("使用自研模型重排与联想，关闭全拼万象模型。")
            case .hybrid: Text("全拼使用万象模型生成候选，自研模型负责重排与联想。")
            case .apple: Text("通过 Apple Intelligence 在设备上预测。")
            }
        }
        .foregroundStyle(.secondary)
        .font(.callout)
    }
}

struct WanxiangDetails: View {
    let status: WanxiangStatus

    var body: some View {
        LabeledContent("全拼万象模型") {
            if status.enabled { Label("已启用", systemImage: "checkmark.circle").symbolRenderingMode(.hierarchical) }
            else if status.installed { Text("已安装，未启用") }
            else { Text("尚未安装") }
        }
        if !status.version.isEmpty {
            LabeledContent("万象版本") { Text(verbatim: status.version).monospacedDigit() }
        }
        if status.bytes > 0 {
            LabeledContent("模型大小") {
                Text(Int64(status.bytes), format: .byteCount(style: .file)).monospacedDigit()
            }
        }
    }
}
