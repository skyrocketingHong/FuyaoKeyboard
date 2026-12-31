// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI

struct SchemeDownloadButton: View {
    let edition: SchemeEdition
    let input: InputConfiguration?
    var modelOnly = false
    let confirm: (SchemeDownload) -> Void
    @State private var loading: Task<Void, Never>?
    @State private var preview: SchemeDownload?
    @State private var failure: LocalizedStringKey?

    var body: some View {
        Group { control }
            .onChange(of: edition) { reset() }
            .onChange(of: input) { reset() }
    }

    private func reset() {
        loading?.cancel()
        failure = nil
        preview = nil
    }

    @ViewBuilder private var control: some View {
        if loading != nil {
            #if os(macOS)
            MacTaskRow(title: "正在查询下载大小") { loading?.cancel() }
            #else
            ProgressView("正在查询下载大小")
            Button("停止") { loading?.cancel() }
            #endif
        } else {
            downloadAction
            .sheet(item: $preview) { plan in
                NavigationStack {
                    Form {
                        LabeledContent("方案版本") { Text(verbatim: plan.version).monospacedDigit() }
                        LabeledContent("输入模式") { Text(plan.input.mode.title) }
                        if let size = plan.deltaBytes { bytes("增量包", size) }
                        if let size = plan.archiveBytes {
                            bytes(plan.edition == .keyboard ? "键盘专用版" : "完整版", size)
                        }
                        if plan.edition == .keyboard {
                            if let size = plan.modelBytes { bytes("万象模型包", size) }
                            else { LabeledContent("万象模型包") { Text("大小未知") } }
                            if plan.input.usesWanxiang {
                                Text("优先复用校验通过的万象模型，缺少匹配文件时下载。")
                            } else { Text("当前模式不启用万象。旧版专用包可能仍需模型文件。") }
                        }
                        if plan.deltaBytes != nil { Text("增量包不可用时会尝试同版整包。") }
                    }
                    .formStyle(.grouped)
                    .navigationTitle("确认下载")
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) { Button("取消") { preview = nil } }
                        ToolbarItem(placement: .confirmationAction) {
                            Button("下载并部署") {
                                preview = nil
                                confirm(plan)
                            }
                        }
                    }
                }
                #if os(macOS)
                .frame(minWidth: 420, idealWidth: 480, minHeight: 360, idealHeight: 430)
                #endif
            }
        }
        if let failure {
            Label { Text(failure).fixedSize(horizontal: false, vertical: true) } icon: {
                Image(systemName: "exclamationmark.triangle").foregroundStyle(.orange)
            }
        }
    }

    @ViewBuilder private var downloadAction: some View {
        #if os(macOS)
        LabeledContent(modelOnly ? LocalizedStringKey("万象模型包") : "在线更新") {
            Button(action: inspect) {
                if modelOnly { Text("下载并启用万象模型") }
                else { Text("下载或更新 FuyaoRime") }
            }
            .disabled(loading != nil)
        }
        #else
        Button(action: inspect) {
            if modelOnly { Label("下载并启用万象模型", systemImage: "arrow.down.circle") }
            else { Label("下载或更新 FuyaoRime", systemImage: "arrow.down.circle") }
        }
        #endif
    }

    private func bytes(_ title: LocalizedStringKey, _ value: Int64) -> some View {
        LabeledContent(title) { Text(value, format: .byteCount(style: .file)).monospacedDigit() }
    }

    private func inspect() {
        guard loading == nil else { return }
        failure = nil
        loading = Task {
            defer { loading = nil }
            do {
                let store = SchemeStore.shared
                let plan = try await store.previewDownload(edition: edition, input: input ?? store.input,
                                                           modelOnly: modelOnly)
                try Task.checkCancellation()
                preview = plan
            } catch SchemeError.missingKeyboardEdition {
                guard !Task.isCancelled else { return }
                failure = "本次发布未提供键盘专用版。可选择完整版，或保留当前方案。"
            } catch {
                if !Task.isCancelled { failure = "下载失败，请检查网络或导入本地 ZIP。" }
            }
        }
    }
}
