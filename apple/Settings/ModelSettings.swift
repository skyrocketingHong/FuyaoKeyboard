import FoundationModels
import KeyboardCore
import SwiftUI
import UniformTypeIdentifiers

struct ModelSettings: View {
    @AppStorage("predictionMode", store: KeyboardStorage.defaults) private var mode = PredictionMode.local
    @AppStorage("allowLocalFallback", store: KeyboardStorage.defaults) private var fallback = false
    @AppStorage("disableContinuation", store: KeyboardStorage.defaults) private var noContinuation = false
    @AppStorage("disableSmartConversion", store: KeyboardStorage.defaults) private var noConversion = false
    @State private var installed = false
    @State private var previous = false
    @State private var choosing = false
    @State private var task: Task<Void, Never>?
    @State private var message: LocalizedStringKey?
    @State private var timing: (cold: Double, median: Double, p95: Double)?
    private let store = ModelStore.shared

    var body: some View {
        Form {
            Section {
                Picker("首选模式", selection: $mode) {
                    ForEach(PredictionMode.allCases, id: \.self) { option in
                        Text(option.title).tag(option)
                    }
                }
                if mode == .apple {
                    Toggle("不可用时使用本地小模型", isOn: $fallback)
                    let model = SystemLanguageModel.default
                    if model.availability != .available || !model.supportsLocale(Locale(identifier: "zh-Hans")) {
                        Text("当前系统模型不可用或不支持简体中文。")
                    }
                }
                if mode != .traditional { Toggle("关闭上屏联想", isOn: $noContinuation) }
                Toggle("智能转换候选", isOn: Binding(get: { !noConversion }, set: { noConversion = !$0 }))
                PredictionStatus()
            } footer: {
                Text("键盘先显示 Rime 候选。预测只调整候选或给出可点选的联想，模型不可用时保留原始结果。")
            }
            Section("本地小模型") {
                LabeledContent("模型状态") {
                    if installed { Label("已安装", systemImage: "checkmark.circle") }
                    else { Text("尚未安装") }
                }
                if task != nil {
                    ProgressView()
                    Button("停止") { task?.cancel() }
                } else {
                    Button("导入 Core ML 模型包…") { choosing = true }
                    if previous {
                        Button("恢复上一版") { run { try await store.rollBack() } }
                    }
                    if installed {
                        Button("测试本机预测速度") { run { timing = try await store.benchmark() } }
                    }
                }
                if let message { Text(message) }
                if let timing {
                    latency("首次预测", timing.cold)
                    latency("中位耗时（P50）", timing.median)
                    latency("P95 耗时", timing.p95)
                }
                Text("选择可信的 KeyboardCoreML.zip。应用会校验摘要并试运行，再切换模型。测速只使用固定样本。")
                    .foregroundStyle(.secondary)
            }
        }
        .fileImporter(isPresented: $choosing, allowedContentTypes: [.zip]) { result in
            run {
                let url = try result.get()
                let granted = url.startAccessingSecurityScopedResource()
                defer { if granted { url.stopAccessingSecurityScopedResource() } }
                try await store.install(from: url)
            }
        }
        .task { await refresh() }
    }

    private func latency(_ title: LocalizedStringResource, _ milliseconds: Double) -> some View {
        LabeledContent(title) {
            Text(Measurement(value: milliseconds, unit: UnitDuration.milliseconds),
                 format: .measurement(width: .abbreviated, usage: .asProvided,
                                      numberFormatStyle: .number.precision(.fractionLength(1))))
                .monospacedDigit()
                .textSelection(.enabled)
        }
    }

    private func refresh() async {
        installed = await store.installed
        previous = await store.canRollBack
    }

    private func run(_ work: @escaping @MainActor () async throws -> Void) {
        message = nil
        timing = nil
        task = Task {
            do {
                try await work()
                message = "操作完成"
            } catch is CancellationError { message = "已停止。" }
            catch { message = "模型校验或推理失败，原有模型仍可使用。" }
            await refresh()
            task = nil
        }
    }
}

struct LearningSettings: View {
    @AppStorage("personalLearning", store: KeyboardStorage.defaults) private var enabled = false
    @AppStorage("keyLearning", store: KeyboardStorage.defaults) private var keys = false
    @AppStorage("historyIndex", store: KeyboardStorage.defaults) private var history = false
    @AppStorage("syncRime", store: KeyboardStorage.defaults) private var sync = false
    @State private var terms = [String: Int]()
    @State private var query = ""
    @State private var status: LocalizedStringKey?
    @State private var versions = 0
    @State private var examples = 0
    @State private var corrections = 0
    @State private var confirmClear = false
    @State private var working = false
    private let ranking = PersonalRanking(root: KeyboardStorage.sharedRoot)
    private let lexicon = PersonalLexicon(root: KeyboardStorage.sharedRoot)

    var body: some View {
        Form {
            Section {
                Toggle("个性化学习", isOn: $enabled)
                Toggle("记录纠错选择", isOn: $keys).disabled(!enabled)
                Toggle("使用 Rime 历史词库", isOn: $history).disabled(!enabled)
                Button("生成或合并 Rime 快照") { sync = true }.disabled(!enabled || sync)
                if sync { Text("等待下次打开键盘时同步。") }
                Button("刷新历史索引") { perform { try ranking.indexHistory() } }.disabled(!enabled || !history)
            } footer: {
                Text("默认关闭。只在允许学习的输入框中记录已确认的选词。快照同步在输入法内执行，管理应用不会打开活跃词库。")
            }
            Section("个人排序") {
                LabeledContent("改选样本") { Text(examples, format: .number) }
                LabeledContent("纠错记录") { Text(corrections, format: .number) }
                LabeledContent("保留版本") { Text(versions, format: .number) }
                Button("训练个人模型") { perform { try ranking.train() } }.disabled(!enabled)
                Button("恢复上一版") { perform { try ranking.rollBack() } }.disabled(versions == 0)
                if let status { Text(status) }
            }
            Section("个人词库") {
                TextField("搜索词条", text: $query)
                let words = terms.keys.filter { query.isEmpty || $0.localizedStandardContains(query) }.sorted()
                ForEach(words, id: \.self) { word in
                    HStack {
                        Text(verbatim: word)
                        Spacer()
                        Text(terms[word] ?? 0, format: .number).foregroundStyle(.secondary)
                        Button("忘记", role: .destructive) {
                            perform {
                                try ranking.forget(word)
                                try lexicon.forget(word)
                            }
                        }.buttonStyle(.borderless)
                    }
                }
                Button("清除学习数据", role: .destructive) { confirmClear = true }
            }
        }
        .disabled(working)
        .overlay { if working { ProgressView() } }
        .confirmationDialog("清除个人词条、关联和排序记录？Rime 用户词库会保留。", isPresented: $confirmClear) {
            Button("清除学习数据", role: .destructive) {
                enabled = false
                history = false
                keys = false
                perform {
                    try ranking.clear()
                    try lexicon.clear()
                }
            }
        }
        .task { perform {} }
    }

    private func perform(_ action: @escaping @Sendable () throws -> Void) {
        working = true
        status = nil
        let store = lexicon
        let model = ranking
        Task {
            defer { working = false }
            do {
                let values = try await Task.detached {
                    try action()
                    return (try store.words(), try model.summary())
                }.value
                terms = values.0
                examples = values.1.samples
                corrections = values.1.corrections
                versions = values.1.versions
            } catch TransferError.empty { status = "索引需要可用的快照。首次训练至少需要 20 条改选记录，后续训练需要新样本。" }
            catch TransferError.invalid { status = "验证未改善，保留原有排序。" }
            catch { status = "无法更新个人词库，请检查访问权限。" }
        }
    }
}
