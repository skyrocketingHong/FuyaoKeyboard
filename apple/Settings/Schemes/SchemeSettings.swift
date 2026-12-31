import KeyboardCore
import SwiftUI
import UniformTypeIdentifiers

struct SchemeSettings: View {
    enum ImportSource { case zip, folder }
    private let initialImport: ImportSource?
    init(initialImport: ImportSource? = nil) { self.initialImport = initialImport }
    @State private var openedPicker = false
    @State private var folderImport = false
    @Environment(\.locale) private var locale
    private let store = SchemeStore.shared
    @AppStorage("schemaID", store: KeyboardStorage.defaults) private var selection = ""
    @State private var snapshot: SchemeSnapshot?
    #if os(iOS)
    @State private var input = InputConfiguration()
    #else
    // Keep the active configuration even if another window changed it after this form opened.
    private let input: InputConfiguration? = nil
    #endif
    @State private var edition = SchemeEdition.keyboard
    @State private var order = [String]()
    @State private var languages = [String: String]()
    @State private var importing = false
    @State private var reverting = false
    @State private var editing = false
    @State private var fileName = ""
    @State private var yaml = ""
    #if os(macOS)
    @Environment(\.scenePhase) private var phase
    @State private var configured = false
    #endif
    @State private var error: LocalizedStringKey?
    @State private var current = false
    @State private var operation: Task<Void, Never>?

    var body: some View {
        Form {
            Section {
                if let snapshot {
                    LabeledContent("已安装方案") {
                        if snapshot.edition == .keyboard { Text("键盘专用版") }
                        else if snapshot.version != nil { Text("完整版") }
                        else { Text("本地导入") }
                    }
                    LabeledContent("方案版本") {
                        if let version = snapshot.version ?? snapshot.wanxiang?.packageVersion {
                            Text(verbatim: version).monospacedDigit().textSelection(.enabled)
                        }
                        else { Text("本地导入") }
                    }
                    #if os(iOS)
                    if let grammar = snapshot.wanxiang { WanxiangDetails(status: grammar) }
                    #endif
                }
                #if os(macOS)
                if snapshot == nil {
                    Label {
                        VStack(alignment: .leading, spacing: 3) {
                            Text("尚未安装输入方案").fontWeight(.medium)
                            Text("下载 FuyaoRime 或从访达拖入本地方案。").foregroundStyle(.secondary)
                        }
                    } icon: { Image(systemName: "character.book.closed") }
                }
                #endif
                if operation != nil && !editing {
                    #if os(macOS)
                    MacTaskRow(title: "正在准备和部署方案") { operation?.cancel() }
                    #else
                    ProgressView("正在准备和部署方案")
                    Button("停止") { operation?.cancel() }
                    #endif
                } else {
                    Picker("下载版本", selection: $edition) {
                        Text("键盘专用版").tag(SchemeEdition.keyboard)
                        Text("完整版").tag(SchemeEdition.full)
                    }
                    .onChange(of: edition) {
                        current = false
                        error = nil
                    }
                    #if os(iOS)
                    InputModeControls(input: $input)
                        .onChange(of: input) { current = false; error = nil }
                    if snapshot == nil && edition == .keyboard && input.usesWanxiang {
                        Text("在线安装会一并下载万象模型。离线可先导入专用包，稍后补装模型。")
                            .font(.callout).foregroundStyle(.secondary)
                    }
                    if let snapshot {
                        if input != snapshot.input {
                            Button("应用输入模式", systemImage: "checkmark.circle") {
                                perform { try await store.configure(input, for: snapshot.id) }
                            }
                        }
                        if input.usesWanxiang, snapshot.wanxiang?.installed == false,
                           snapshot.wanxiang?.packageVersion != nil {
                            SchemeDownloadButton(edition: .keyboard, input: input, modelOnly: true) { plan in
                                perform { try await store.installDownload(plan) }
                            }
                        }
                    }
                    #endif
                    SchemeDownloadButton(edition: edition, input: input) { plan in
                        perform { current = try await !store.installDownload(plan) }
                    }
                    #if os(macOS)
                    LabeledContent("本地方案") {
                        Menu("导入…") { importActions }.fixedSize()
                    }
                    #else
                    importActions
                    #endif
                    if store.canRollback {
                        Button("恢复上一版", systemImage: "arrow.uturn.backward") { reverting = true }
                    }
                }
                if current {
                    Label("已是最新版本", systemImage: "checkmark.circle").foregroundStyle(.secondary)
                }
                #if os(macOS)
                if configured && !current && error == nil {
                    Label("方案已部署", systemImage: "checkmark.circle").foregroundStyle(.secondary)
                }
                #endif
                if let error, !editing { failureLabel(error) }
            } header: {
                #if os(macOS)
                Text("安装与更新")
                #endif
            } footer: {
                #if os(macOS)
                Text("可拖入方案文件夹或 ZIP，也可同时拖入同版万象模型 ZIP。文件夹须包含 default.yaml。仅导入可信方案，更新会保留个人词库和已编辑的配置。")
                #else
                Text("新版键盘专用包可独立使用。可同时选择同版万象模型 ZIP，或部署后单独导入模型。完整版已含万象模型。")
                Text("导入文件夹时请选择包含 default.yaml 的方案根目录。")
                Text("仅导入可信方案。只使用应用内置脚本，更新会保留个人词库和已编辑的配置。未安装方案时可直接输入英文。")
                #endif
            }

            #if os(iOS)
            Section {
                NavigationLink {
                    ModelSettings().navigationTitle("文字预测").formStyle(.grouped)
                } label: { Label("管理与导入自研模型", systemImage: "cpu") }
            }
            .disabled(operation != nil)
            #endif
            if let snapshot {
                Section("输入方案") {
                    Picker("默认方案", selection: $selection) {
                        Text("自动").tag("")
                        ForEach(order, id: \.self) { id in
                            Text(verbatim: title(id, snapshot)).tag(id)
                        }
                    }
                    ForEach(order, id: \.self) { id in
                        HStack(spacing: 10) {
                            Text(verbatim: title(id, snapshot))
                                .fixedSize(horizontal: false, vertical: true)
                            Spacer(minLength: 4)
                            #if os(macOS)
                            languagePicker(id)
                                .labelsHidden()
                                .accessibilityLabel(Text("\(title(id, snapshot))的输入语言"))
                            ControlGroup { reorderActions(id) }
                                .labelStyle(.iconOnly)
                                .controlSize(.small)
                            #else
                            Menu("调整方案", systemImage: "ellipsis.circle") {
                                languagePicker(id)
                                reorderActions(id)
                            }
                            .accessibilityValue(languageLabel(id))
                            #endif
                        }
                    }
                    #if os(macOS)
                    .onMove { from, to in
                        order.move(fromOffsets: from, toOffset: to)
                        KeyboardStorage.defaults.set(order, forKey: "schemaOrder")
                    }
                    #endif
                }
                .disabled(operation != nil)
                Section {
                    #if os(macOS)
                    DisclosureGroup("编辑配置") { configurationFiles(snapshot) }
                    #else
                    configurationFiles(snapshot)
                    #endif
                } header: {
                    #if os(iOS)
                    Text("编辑配置")
                    #endif
                }
                .disabled(operation != nil)
            }
        }
        .formStyle(.grouped)
        .navigationTitle("输入方案")
        #if os(macOS)
        .modifier(MacImportDrop(title: "导入并部署这些方案文件？",
                                enabled: operation == nil && !editing && !reverting && !importing && !folderImport,
                                maximum: 2) { urls in
            importFiles(.success(urls))
        })
        .onChange(of: phase) {
            if phase == .active, operation == nil, !editing, store.active?.id != snapshot?.id { refresh() }
        }
        #endif
        .onAppear {
            refresh()
            guard !openedPicker else { return }
            openedPicker = true
            switch initialImport {
            case .zip: importing = true
            case .folder: folderImport = true
            case nil: break
            }
        }
        .fileImporter(isPresented: $folderImport, allowedContentTypes: [.folder]) { result in
            importFiles(result.map { [$0] }, folder: true)
        }
        .fileImporter(isPresented: $importing, allowedContentTypes: [.zip], allowsMultipleSelection: true) { result in
            importFiles(result, folder: false)
        }
        .confirmationDialog("恢复上一版方案和配置？", isPresented: $reverting) {
            Button("恢复上一版") { perform { try await store.rollback() } }
        }
        .sheet(isPresented: $editing) {
            NavigationStack {
                VStack {
                    TextEditor(text: $yaml)
                        .font(.system(.body, design: .monospaced))
                        .autocorrectionDisabled()
                        #if os(iOS)
                        .textInputAutocapitalization(.never)
                        #endif
                        .accessibilityLabel(Text(verbatim: fileName))
                    if let error { failureLabel(error) }
                    if operation != nil { ProgressView("正在部署") }
                }
                .padding()
                .navigationTitle(Text(verbatim: fileName))
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("取消", role: .cancel) {
                            operation?.cancel()
                            editing = false
                            error = nil
                        }
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("保存并部署") {
                            guard let id = snapshot?.id else { return }
                            perform {
                                try await store.save(fileName, text: yaml, in: id)
                                editing = false
                            }
                        }
                        .disabled(operation != nil)
                        #if os(macOS)
                        .keyboardShortcut("s")
                        .help("保存并部署")
                        #endif
                    }
                    .visibilityPriority(.high)
                }
            }
            .interactiveDismissDisabled()
            #if os(macOS)
            .frame(minWidth: 440, idealWidth: 660, minHeight: 340, idealHeight: 500)
            #endif
        }
    }

    @ViewBuilder private var importActions: some View {
        Button("导入本地 ZIP", systemImage: "doc.zipper") { importing = true }
            #if os(macOS)
            .keyboardShortcut("o", modifiers: .command)
            #endif
        Button("导入本地文件夹", systemImage: "folder") { folderImport = true }
    }

    private func importFiles(_ result: Result<[URL], Error>, folder: Bool? = nil) {
        perform {
            let urls: [URL]
            do { urls = try result.get() }
            catch is CancellationError, CocoaError.userCancelled, URLError.cancelled { throw CancellationError() }
            catch { throw folder == true ? SchemeError.invalidFolder : SchemeError.unreadableArchive }
            guard (1...2).contains(urls.count), urls.allSatisfy(\.isFileURL) else { throw SchemeError.invalidArchive }
            let scoped = urls.filter { $0.startAccessingSecurityScopedResource() }
            defer { scoped.forEach { $0.stopAccessingSecurityScopedResource() } }
            let directory = folder ?? (urls.count == 1 && (try? urls[0].resourceValues(forKeys: [.isDirectoryKey]).isDirectory) == true)
            if directory {
                guard urls.count == 1 else { throw SchemeError.invalidFolder }
                try await store.installFolder(urls[0], input: input)
            } else if urls.count == 1 { try await store.install(urls[0], input: input) }
            else { try await store.installPair(urls[0], urls[1], input: input) }
        }
    }

    private func languagePicker(_ id: String) -> some View {
        Picker("输入语言", selection: language(id)) {
            Text("自动").tag("")
            Text("简体中文").tag("zh-Hans")
            Text("繁体中文").tag("zh-Hant")
            Text("粤语").tag("yue")
            Text("日语").tag("ja")
            Text("英语").tag("en")
        }
    }

    @ViewBuilder private func reorderActions(_ id: String) -> some View {
        Button("上移", systemImage: "chevron.up") { move(id, by: -1) }
            .disabled(id == order.first).help("上移")
        Button("下移", systemImage: "chevron.down") { move(id, by: 1) }
            .disabled(id == order.last).help("下移")
    }

    private func configurationFiles(_ snapshot: SchemeSnapshot) -> some View {
        ForEach(store.editableFiles, id: \.self) { file in
            Button {
                do {
                    yaml = try store.yaml(file)
                    fileName = file
                    error = nil
                    editing = true
                } catch { self.error = "无法读取配置文件。" }
            } label: {
                HStack {
                    Text(verbatim: file).monospaced()
                    if snapshot.edits.contains(file) {
                        Image(systemName: "pencil").accessibilityLabel("已编辑")
                    }
                }
            }
        }
    }

    private func refresh() {
        snapshot = store.active
        #if os(iOS)
        input = snapshot?.input ?? .initial()
        #endif
        edition = .preferred(for: snapshot)
        let ids = snapshot?.schemas.map(\.id) ?? []
        let saved = KeyboardStorage.defaults.stringArray(forKey: "schemaOrder") ?? []
        var seen = Set<String>()
        order = (saved + ids).filter { ids.contains($0) && seen.insert($0).inserted }
        if snapshot != nil && !ids.contains(selection) { selection = "" }
        languages = KeyboardStorage.defaults.dictionary(forKey: "schemaLanguages") as? [String: String] ?? [:]
    }

    private func title(_ id: String, _ snapshot: SchemeSnapshot) -> String {
        snapshot.schemas.first { $0.id == id }?.name ?? id
    }

    private func language(_ id: String) -> Binding<String> {
        Binding {
            languages[id] ?? ""
        } set: { tag in
            languages[id] = tag.isEmpty ? nil : tag
            KeyboardStorage.defaults.set(languages, forKey: "schemaLanguages")
        }
    }

    private func languageLabel(_ id: String) -> Text {
        guard let tag = languages[id] else { return Text("自动") }
        return Text(verbatim: locale.localizedString(forIdentifier: tag) ?? tag)
    }

    private func move(_ id: String, by offset: Int) {
        guard let index = order.firstIndex(of: id), order.indices.contains(index + offset) else { return }
        order.swapAt(index, index + offset)
        KeyboardStorage.defaults.set(order, forKey: "schemaOrder")
    }

    private func failureLabel(_ message: LocalizedStringKey) -> some View {
        Label {
            Text(message).fixedSize(horizontal: false, vertical: true)
        } icon: {
            Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.red)
        }
    }

    private func failureMessage(_ error: any Error) -> LocalizedStringKey {
        switch error {
        case SchemeError.invalidFolder: "无法导入此目录。请检查访问权限并移除链接，选择包含 default.yaml 的本地文件夹。"
        case SchemeError.unreadableArchive: "无法读取 ZIP。请将文件存到本机后重新选择。"
        case SchemeError.invalidArchive: "ZIP 已损坏或格式不受支持。请选择完整的方案包。"
        case SchemeError.archiveTooLarge: "方案包过大或包含的文件过多。请选择较小的完整方案包。"
        case SchemeError.grammarConflict: "无法核验万象配置，请检查全拼补丁。原方案已保留。"
        case SchemeError.missingKeyboardEdition: "本次发布未提供键盘专用版。可选择完整版，或保留当前方案。"
        case SchemeError.missingModel: "缺少匹配的万象模型。请同时选择专用包和同版模型 ZIP。"
        case SchemeError.missingDefault: "ZIP 根目录缺少 default.yaml。请选择完整的方案包。"
        case SchemeError.incompatibleDelta: "增量包无法单独导入。请下载完整包，或使用应用内更新。"
        case SchemeError.storageUnavailable: "无法读写共享方案目录。请检查应用的安装和访问权限。"
        case SchemeError.insufficientSpace: "存储空间不足，请腾出空间后重试。"
        case SchemeError.deploymentBusy: "另一个窗口正在部署方案，请稍后再试。"
        case SchemeError.invalidEdit: "配置已更新，请重新打开文件。"
        case SchemeError.missingSnapshot: "找不到完整的方案快照，无法切换版本。"
        case SchemeError.engineUnavailable: "Rime 引擎或所需插件不可用，请重新安装应用。"
        case SchemeError.deploymentFailed: "Rime 无法部署方案，请检查方案文件和 YAML 格式。"
        case SchemeError.updateUnavailable, is URLError, is DecodingError: "下载失败，请检查网络或导入本地 ZIP。"
        default: "操作未完成，当前方案未更改。"
        }
    }

    private func perform(_ action: @escaping @MainActor () async throws -> Void) {
        guard operation == nil else { return }
        current = false
        error = nil
        #if os(macOS)
        configured = false
        #endif
        operation = Task {
            defer { operation = nil }
            do {
                try await action()
                refresh()
                #if os(macOS)
                configured = true
                #endif
            } catch is CancellationError, CocoaError.userCancelled, URLError.cancelled {
                return
            } catch {
                guard !Task.isCancelled else { return }
                self.error = failureMessage(error)
            }
        }
    }
}
