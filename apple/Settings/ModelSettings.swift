import CoreML
import FoundationModels
import KeyboardCore
import SwiftUI
import UniformTypeIdentifiers

struct ModelSettings: View {
    private enum Operation {
        case maintenance, deployment, importModel, importWanxiang

        var deploysScheme: Bool { self == .deployment || self == .importWanxiang }
    }

    @AppStorage("requestedInputMode", store: KeyboardStorage.defaults) private var requestedMode = ""
    @State private var input = InputConfiguration()
    @State private var applied = InputConfiguration()
    @State private var snapshot: SchemeSnapshot?
    @State private var info: LocalModelInfo?
    @State private var knowledgeVersion: Int?
    @State private var previousKnowledge = false
    @State private var activeOperation: Operation = .maintenance
    private let schemes = SchemeStore.shared
    @AppStorage("allowLocalFallback", store: KeyboardStorage.defaults) private var fallback = false
    @AppStorage("disableContinuation", store: KeyboardStorage.defaults) private var noContinuation = false
    #if os(iOS)
    @AppStorage("disableSmartConversion", store: KeyboardStorage.defaults) private var noConversion = false
    #else
    @AppStorage("personalLearning", store: KeyboardStorage.defaults) private var learning = false
    #endif
    @State private var installed = false
    @State private var previous = false
    @State private var choosing = false
    @State private var wanxiangTarget: UUID?
    @State private var importFailure: LocalizedStringKey?
    @State private var task: Task<Void, Never>?
    @State private var message: LocalizedStringKey?
    @State private var timing: (cold: Double, median: Double, p95: Double)?
    private let store = ModelStore.shared

    var body: some View {
        Form {
            Section {
                InputModeControls(input: $input)
                if input != applied || (snapshot != nil && snapshot?.input == nil) {
                    #if os(macOS)
                    LabeledContent("当前设置") { Text(applied.mode.title) }
                    HStack {
                        Spacer()
                        if input != applied { Button("撤销更改") { input = applied } }
                        applyButton.buttonStyle(.borderedProminent).keyboardShortcut(.return, modifiers: .command)
                    }
                    #else
                    applyButton
                    #endif
                }
                #if os(iOS)
                LabeledContent("当前设置") { Text(applied.mode.title) }
                #endif
                if input.mode == .apple {
                    Toggle("不可用时使用本地小模型", isOn: $fallback)
                    let model = SystemLanguageModel.default
                    if model.availability != .available || !model.supportsLocale(Locale(identifier: "zh-Hans")) {
                        Text("当前系统模型不可用或不支持简体中文。")
                    }
                }
                if input.mode != .traditional {
                    #if os(macOS)
                    Toggle("上屏联想", isOn: Binding(get: { !noContinuation }, set: { noContinuation = !$0 }))
                    #else
                    Toggle("关闭上屏联想", isOn: $noContinuation)
                    #endif
                }
                #if os(iOS)
                Toggle("智能转换候选", isOn: Binding(get: { !noConversion }, set: { noConversion = !$0 }))
                #endif
                PredictionStatus()
            } footer: {
                #if os(iOS)
                Text("键盘先显示 Rime 候选。预测可调整排序或提供联想，模型不可用时保留原始结果。")
                #endif
            }
            .disabled(task != nil)
            if let snapshot, let grammar = snapshot.wanxiang {
                Section {
                    WanxiangDetails(status: grammar)
                    if !grammar.installed && input.usesWanxiang && grammar.packageVersion != nil {
                        SchemeDownloadButton(edition: .keyboard, input: input, modelOnly: true) { plan in
                            run(.deployment) { try await schemes.installDownload(plan) }
                        }
                        #if os(macOS)
                        LabeledContent("本地文件") {
                            Button("导入万象模型…") {
                                wanxiangTarget = snapshot.id
                                choosing = true
                            }
                        }
                        Text("请选择与键盘专用版相同版本的万象模型 ZIP。导入后将应用所选输入模式。")
                            .foregroundStyle(.secondary)
                        #else
                        Text("缺少万象时仍可输入。也可在输入方案中导入同版万象模型 ZIP。")
                            .foregroundStyle(.secondary)
                        #endif
                    }
                }
                .disabled(task != nil)
                #if os(macOS)
                .modifier(MacImportDrop(title: "导入万象模型并应用所选输入模式？",
                                        enabled: task == nil && !choosing && input.usesWanxiang &&
                                            !grammar.installed && grammar.packageVersion != nil) { urls in
                    if let url = urls.first { importModel(.success(url), target: snapshot.id) }
                })
                #endif
            }
            if task != nil || message != nil {
                Section {
                    if task != nil {
                        #if os(macOS)
                        MacTaskRow(title: activeOperation.deploysScheme ? "正在准备和部署方案" : "正在处理模型") {
                            task?.cancel()
                        }
                        #else
                        if activeOperation.deploysScheme { ProgressView("正在准备和部署方案") }
                        else { ProgressView() }
                        Button("停止") { task?.cancel() }
                        #endif
                    }
                    if let message { Text(message) }
                }
            }
            Section {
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
                        LabeledContent("权重标识") {
                            Text(verbatim: checkpoint).font(.callout.monospaced())
                                .textSelection(.enabled).fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    LabeledContent("本机占用") { Text(info.bytes, format: .byteCount(style: .file)).monospacedDigit() }
                }
                if let knowledgeVersion {
                    LabeledContent("动态词库版本") { Text(verbatim: String(knowledgeVersion)).monospacedDigit() }
                }
                #if os(macOS)
                if installed { predictionState }
                #else
                predictionState
                #endif
                if !installed && applied.mode.predictor == .local {
                    Text("尚未安装自研模型，当前使用 Rime 候选。").foregroundStyle(.secondary)
                }
                if task == nil {
                    #if os(macOS)
                    LabeledContent("模型与动态词库") {
                        Button("导入…") { chooseModel() }.keyboardShortcut("o")
                    }
                    if installed {
                        LabeledContent("预测性能") {
                            Button("测试本机预测速度") { run { timing = try await store.benchmark() } }
                        }
                    }
                    if previous || previousKnowledge {
                        LabeledContent("版本管理") {
                            Menu("恢复上一版") { rollbackActions }.fixedSize()
                        }
                    }
                    #else
                    Button("导入模型或动态词库…") { chooseModel() }
                    rollbackActions
                    if installed {
                        Button("测试本机预测速度") { run { timing = try await store.benchmark() } }
                    }
                    #endif
                }
                if let timing {
                    latency("首次预测", timing.cold)
                    latency("中位耗时（P50）", timing.median)
                    latency("P95 耗时", timing.p95)
                }
            } header: {
                Text("自研模型")
            } footer: {
                #if os(macOS)
                Text("可拖入 KeyboardCoreML.zip（格式 4 至 6）或已签名的动态词库 ZIP。动态词库需要格式 6 的模型。")
                #else
                Text("请选择 Apple 版 KeyboardCoreML.zip，支持 Core ML 格式 4 至 6。V7 预览版使用格式 6。")
                Text("已签名的动态词库 ZIP 可单独导入和回滚，需搭配格式 6 的模型。测速只使用固定样本。")
                #endif
            }
            #if os(macOS)
            .modifier(MacImportDrop(title: "导入这个模型或动态词库？", enabled: task == nil && !choosing) { urls in
                if let url = urls.first { importModel(.success(url), target: nil) }
            })
            #endif
            #if os(macOS)
            Section("学习与隐私") {
                NavigationLink {
                    LearningSettings().navigationTitle("个人学习").formStyle(.grouped)
                } label: {
                    LabeledContent("个人学习") {
                        if learning { Text("已启用") } else { Text("已关闭") }
                    }
                }
                .disabled(task != nil)
            }
            #endif
        }
        .fileImporter(isPresented: $choosing, allowedContentTypes: [.zip]) { result in
            importModel(result, target: wanxiangTarget)
        }
        .alert("未能导入文件", isPresented: Binding(
            get: { importFailure != nil },
            set: { if !$0 { importFailure = nil } }
        )) {} message: {
            if let importFailure { Text(importFailure) }
        }
        .task {
            await refresh(preserveDraft: input != applied)
            receiveMode()
        }
        .onChange(of: requestedMode) { receiveMode() }
    }

    private var applyButton: some View {
        Button("应用输入模式", systemImage: "checkmark.circle") {
            run(.deployment) { try await schemes.configure(input, for: snapshot?.id) }
        }
    }

    private var predictionState: some View {
        LabeledContent("自研预测") {
            if applied.mode == .traditional || (applied.mode == .apple && !fallback) { Text("已关闭") }
            else if !installed { Text("尚未安装") }
            else if applied.mode == .apple { Text("仅在系统模型不可用时使用") }
            else { Text("已启用，按需加载") }
        }
    }

    @ViewBuilder private var rollbackActions: some View {
        if previous {
            #if os(macOS)
            Button("恢复上一版模型") { run { try await store.rollBack() } }
            #else
            Button("恢复上一版") { run { try await store.rollBack() } }
            #endif
        }
        if previousKnowledge {
            Button("恢复上一版动态词库") { run { try await store.rollBackKnowledge() } }
        }
    }

    private func chooseModel() {
        wanxiangTarget = nil
        choosing = true
    }

    private func importModel(_ result: Result<URL, Error>, target: UUID?) {
        run(target == nil ? .importModel : .importWanxiang) {
            let url = try result.get()
            guard url.isFileURL else { throw ModelFailure.invalidPackage }
            let granted = url.startAccessingSecurityScopedResource()
            defer { if granted { url.stopAccessingSecurityScopedResource() } }
            if let target {
                try await schemes.configure(input, for: target, model: url)
            } else {
                try await store.install(from: url)
            }
        }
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

    private func importMessage(_ error: any Error, wanxiang: Bool) -> LocalizedStringKey {
        switch error {
        case CocoaError.fileReadNoPermission, CocoaError.fileReadNoSuchFile:
            return "无法读取 ZIP。请将文件存到本机后重新选择。"
        case CocoaError.fileWriteNoPermission, SchemeError.storageUnavailable:
            return "无法写入模型目录，请检查应用的安装和访问权限。"
        case CocoaError.fileWriteOutOfSpace, SchemeError.insufficientSpace:
            return "存储空间不足，请腾出空间后重试。"
        case SchemeError.deploymentBusy:
            return "另一个窗口正在部署方案，请稍后再试。"
        case SchemeError.invalidEdit:
            return "方案已更新。请重新打开输入模型页，选择匹配的万象模型。"
        case SchemeError.invalidArchive, SchemeError.missingModel:
            return "万象模型校验失败。请重新选择与键盘专用版相同版本的模型 ZIP。"
        case ModelFailure.unsupported:
            return "此模型的格式、语言或网络结构不受支持。请选择适用于简体中文的 Apple 版模型。"
        case TransferError.tooLarge:
            return "ZIP 过大或文件过多。请选择 Apple 版 KeyboardCoreML.zip 或已签名的动态词库 ZIP。"
        case ModelFailure.invalidPackage, TransferError.invalid, is DecodingError:
            return "文件内容、版本或校验信息不符。请检查 Apple 版模型包或签名词库是否完整，动态词库需使用更新的版本。"
        case ModelFailure.lowMemory:
            return "可用内存不足。请关闭其他应用后重试。"
        case ModelFailure.invalidOutput:
            return "模型试运行结果无效，原有模型已保留。"
        default:
            if (error as NSError).domain == MLModelErrorDomain {
                return "Core ML 无法编译或运行模型。请检查模型包与当前系统是否兼容。"
            }
            return wanxiang ? "万象模型导入失败，原方案已保留。" : "模型或动态词库导入失败，原有文件已保留。"
        }
    }

    private func run(_ operation: Operation = .maintenance, _ work: @escaping @MainActor () async throws -> Void) {
        guard task == nil else { return }
        activeOperation = operation
        message = nil
        timing = nil
        task = Task {
            do {
                try await work()
                message = "操作完成"
            } catch is CancellationError, CocoaError.userCancelled, URLError.cancelled { message = "已停止。" }
            catch SchemeError.grammarConflict { message = "无法核验万象配置，请检查全拼补丁。原方案已保留。" }
            catch {
                switch operation {
                case .importModel, .importWanxiang:
                    importFailure = importMessage(error, wanxiang: operation == .importWanxiang)
                case .deployment:
                    message = "模式切换或万象下载失败，原方案已保留。"
                case .maintenance:
                    message = "模型校验或推理失败，原有模型仍可使用。"
                }
            }
            await refresh(preserveDraft: !operation.deploysScheme)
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
    #if os(macOS)
    @State private var browsing = false
    #else
    @State private var query = ""
    #endif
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
            #if os(macOS)
            if let status {
                Section {
                    Label { Text(status).fixedSize(horizontal: false, vertical: true) } icon: {
                        Image(systemName: "info.circle")
                    }
                    KeychainAccessButton(item: .personal) { perform {} }
                }
            }
            #endif
            Section {
                Toggle("个性化学习", isOn: $enabled)
                Toggle("记录纠错选择", isOn: $keys).disabled(!enabled)
                Toggle("使用 Rime 历史词库", isOn: $history).disabled(!enabled)
                #if os(macOS)
                LabeledContent("Rime 词库快照") {
                    if sync { Text("等待下次打开键盘时同步。") }
                    else { Button("生成或合并快照") { sync = true }.disabled(!enabled) }
                }
                if history {
                    LabeledContent("历史索引") {
                        Button("刷新历史索引") { perform { try ranking.indexHistory() } }.disabled(!enabled)
                    }
                }
                #else
                Button("生成或合并 Rime 快照") { sync = true }.disabled(!enabled || sync)
                if sync { Text("等待下次打开键盘时同步。") }
                Button("刷新历史索引") { perform { try ranking.indexHistory() } }.disabled(!enabled || !history)
                #endif
            } footer: {
                Text("默认关闭。只在允许学习的输入框中记录已确认的选词。快照同步在输入法内执行，管理应用不会打开活跃词库。")
            }
            Section {
                LabeledContent("改选样本") { Text(examples, format: .number) }
                LabeledContent("纠错记录") { Text(corrections, format: .number) }
                LabeledContent("保留版本") { Text(versions, format: .number) }
                Toggle("空闲时自动训练", isOn: $automatic).disabled(!enabled)
                #if os(macOS)
                LabeledContent("个人模型") {
                    HStack {
                        if versions > 0 { restoreButton }
                        trainButton
                    }
                }
                #else
                trainButton
                restoreButton
                #endif
                #if os(iOS)
                if let status { Text(status) }
                #endif
            } header: {
                Text("个人排序")
            } footer: {
                Text("至少需要 8 次有效改选。同一个词最多计入 4 次，验证通过后才更新。")
            }
            Section("个人词库") {
                #if os(macOS)
                LabeledContent("已学习词条") {
                    HStack {
                        Text(terms.count, format: .number).foregroundStyle(.secondary).monospacedDigit()
                        Button("管理词条…") { browsing = true }.disabled(terms.isEmpty)
                    }
                }
                #else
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
                #endif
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
        #if os(macOS)
        .sheet(isPresented: $browsing) {
            MacPersonalDictionary(terms: terms, working: working, status: status) { word in
                perform {
                    try ranking.forget(word)
                    try lexicon.forget(word)
                }
            }
        }
        #endif
    }

    private var trainButton: some View {
        Button("训练个人模型") {
            perform { try ranking.train { KeyboardStorage.defaults.bool(forKey: "personalLearning") } }
        }.disabled(!enabled || examples < 8)
    }

    private var restoreButton: some View {
        Button("恢复上一版") { perform { try ranking.rollBack() } }.disabled(versions == 0)
    }

    private func perform(_ action: @escaping @Sendable () throws -> Void) {
        guard !working else { return }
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
            catch {
                #if os(macOS)
                if DeviceKeychain.personal.needsAuthorization {
                    terms.removeAll()
                    status = "无法读取加密数据。请授权当前应用访问钥匙串。"
                    return
                }
                #endif
                status = "无法更新个人词库，请检查访问权限。"
            }
        }
    }
}
