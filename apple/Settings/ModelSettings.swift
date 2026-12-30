import FoundationModels
import KeyboardCore
import SwiftUI
import UniformTypeIdentifiers

struct ModelSettings: View {
    @AppStorage("requestedInputMode", store: KeyboardStorage.defaults) private var requestedMode = ""
    @State private var input = InputConfiguration()
    @State private var applied = InputConfiguration()
    @State private var snapshot: SchemeSnapshot?
    @State private var info: LocalModelInfo?
    @State private var knowledgeVersion: Int?
    @State private var previousKnowledge = false
    @State private var deploying = false
    private let schemes = SchemeStore.shared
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
                InputModeControls(input: $input)
                if input != applied || (snapshot != nil && snapshot?.input == nil) {
                    Button("应用输入模式", systemImage: "checkmark.circle") {
                        run(deployment: true) { try await schemes.configure(input, for: snapshot?.id) }
                    }
                }
                LabeledContent("当前设置") { Text(applied.mode.title) }
                if input.mode == .apple {
                    Toggle("不可用时使用本地小模型", isOn: $fallback)
                    let model = SystemLanguageModel.default
                    if model.availability != .available || !model.supportsLocale(Locale(identifier: "zh-Hans")) {
                        Text("当前系统模型不可用或不支持简体中文。")
                    }
                }
                if input.mode != .traditional { Toggle("关闭上屏联想", isOn: $noContinuation) }
                Toggle("智能转换候选", isOn: Binding(get: { !noConversion }, set: { noConversion = !$0 }))
                PredictionStatus()
            } footer: {
                Text("键盘先显示 Rime 候选。预测只调整候选或给出可点选的联想，模型不可用时保留原始结果。")
            }
            .disabled(task != nil)
            if let snapshot, let grammar = snapshot.wanxiang {
                Section {
                    WanxiangDetails(status: grammar)
                    if !grammar.installed && input.usesWanxiang && grammar.packageVersion != nil {
                        SchemeDownloadButton(edition: .keyboard, input: input, modelOnly: true) { plan in
                            run(deployment: true) { try await schemes.installDownload(plan) }
                        }
                        Text("缺少万象时仍可输入。也可在输入方案中导入同版万象模型 ZIP。")
                            .foregroundStyle(.secondary)
                    }
                }
                .disabled(task != nil)
            }
            if task != nil || message != nil {
                Section {
                    if task != nil {
                        if deploying { ProgressView("正在准备和部署方案") }
                        else { ProgressView() }
                        Button("停止") { task?.cancel() }
                    }
                    if let message { Text(message) }
                }
            }
            Section("自研模型") {
                LabeledContent("模型状态") {
                    if installed { Label("已安装", systemImage: "checkmark.circle") }
                    else { Text("尚未安装") }
                }
                if let info {
                    LabeledContent("模型格式") {
                        Text(verbatim: "Core ML · F" + String(info.format) + (info.modelVersion.map { " · v" + $0 } ?? ""))
                            .monospacedDigit().textSelection(.enabled)
                    }
                    if let checkpoint = info.checkpoint {
                        LabeledContent("权重标识") { Text(verbatim: checkpoint).monospaced().textSelection(.enabled) }
                    }
                    LabeledContent("本机占用") { Text(info.bytes, format: .byteCount(style: .file)).monospacedDigit() }
                }
                if let knowledgeVersion {
                    LabeledContent("动态词库版本") { Text(verbatim: String(knowledgeVersion)).monospacedDigit() }
                }
                LabeledContent("自研预测") {
                    if applied.mode == .traditional || (applied.mode == .apple && !fallback) { Text("已关闭") }
                    else if !installed { Text("尚未安装") }
                    else if applied.mode == .apple { Text("仅在系统模型不可用时使用") }
                    else { Text("已启用，按需加载") }
                }
                if !installed && applied.mode.predictor == .local {
                    Text("尚未安装自研模型，当前使用 Rime 候选。").foregroundStyle(.secondary)
                }
                if task == nil {
                    Button("导入模型或动态词库…") { choosing = true }
                    if previous {
                        Button("恢复上一版") { run { try await store.rollBack() } }
                    }
                    if previousKnowledge {
                        Button("恢复上一版动态词库") { run { try await store.rollBackKnowledge() } }
                    }
                    if installed {
                        Button("测试本机预测速度") { run { timing = try await store.benchmark() } }
                    }
                }
                if let timing {
                    latency("首次预测", timing.cold)
                    latency("中位耗时（P50）", timing.median)
                    latency("P95 耗时", timing.p95)
                }
                Text("导入 KeyboardCoreML.zip 或签名动态词库 ZIP。动态词库搭配格式 6 模型使用，可单独更新与回滚。测速只使用固定样本。")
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
        .task { await refresh(); receiveMode() }
        .onChange(of: requestedMode) { receiveMode() }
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

    private func receiveMode() {
        guard let requested = InputMode(rawValue: requestedMode) else { return }
        input.mode = requested
        requestedMode = ""
    }

    private func refresh(preserveDraft: Bool = false) async {
        snapshot = schemes.active
        applied = snapshot?.input ?? .initial()
        if !preserveDraft { input = applied }
        info = await store.information
        installed = await store.installed
        previous = await store.canRollBack
        knowledgeVersion = await store.knowledgeVersion
        previousKnowledge = await store.canRollBackKnowledge
    }

    private func run(deployment: Bool = false, _ work: @escaping @MainActor () async throws -> Void) {
        guard task == nil else { return }
        deploying = deployment
        message = nil
        timing = nil
        task = Task {
            do {
                try await work()
                message = "操作完成"
            } catch is CancellationError { message = "已停止。" }
            catch SchemeError.grammarConflict { message = "无法核验万象配置，请检查全拼补丁。原方案已保留。" }
            catch {
                message = deployment ? "模式切换或万象下载失败，原方案已保留。" : "模型校验或推理失败，原有模型仍可使用。"
            }
            await refresh(preserveDraft: !deployment)
            task = nil
        }
    }
}

struct LearningSettings: View {
    @AppStorage("personalLearning", store: KeyboardStorage.defaults) private var enabled = false
    @AppStorage(PersonalRanking.automaticKey, store: KeyboardStorage.defaults) private var automatic = true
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
            Section {
                LabeledContent("改选样本") { Text(examples, format: .number) }
                LabeledContent("纠错记录") { Text(corrections, format: .number) }
                LabeledContent("保留版本") { Text(versions, format: .number) }
                Toggle("空闲时自动训练", isOn: $automatic).disabled(!enabled)
                Button("训练个人模型") {
                    perform { try ranking.train { KeyboardStorage.defaults.bool(forKey: "personalLearning") } }
                }.disabled(!enabled || examples < 8)
                Button("恢复上一版") { perform { try ranking.rollBack() } }.disabled(versions == 0)
                if let status { Text(status) }
            } header: {
                Text("个人排序")
            } footer: {
                Text("至少需要 8 次有效改选。同一个词最多计入 4 次，验证通过后才更新。")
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
            } catch TransferError.empty { status = "索引需要可用的快照。训练需要不同词的有效改选和新的验证样本。" }
            catch TransferError.invalid { status = "验证未改善，保留原有排序。" }
            catch { status = "无法更新个人词库，请检查访问权限。" }
        }
    }
}
