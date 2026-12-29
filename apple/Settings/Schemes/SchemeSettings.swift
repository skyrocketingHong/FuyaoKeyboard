import KeyboardCore
import SwiftUI
import UniformTypeIdentifiers

struct SchemeSettings: View {
    @Environment(\.locale) private var locale
    private let store = SchemeStore.shared
    @AppStorage("schemaID", store: KeyboardStorage.defaults) private var selection = ""
    @State private var snapshot: SchemeSnapshot?
    @State private var order = [String]()
    @State private var languages = [String: String]()
    @State private var importing = false
    @State private var reverting = false
    @State private var editing = false
    @State private var fileName = ""
    @State private var yaml = ""
    @State private var error: LocalizedStringKey?
    @State private var current = false
    @State private var operation: Task<Void, Never>?

    var body: some View {
        Form {
            Section {
                if let snapshot {
                    LabeledContent("方案版本") {
                        if let version = snapshot.version { Text(verbatim: version).monospacedDigit() }
                        else { Text("本地导入") }
                    }
                }
                if operation != nil && !editing {
                    ProgressView("正在准备和部署方案")
                    Button("停止") { operation?.cancel() }
                } else {
                    Button("下载或更新 FuyaoRime", systemImage: "arrow.down.circle") {
                        perform { current = try await !store.update() }
                    }
                    Button("导入本地 ZIP", systemImage: "folder") { importing = true }
                    if store.canRollback {
                        Button("恢复上一版", systemImage: "arrow.uturn.backward") { reverting = true }
                    }
                }
                if current { Text("已是最新版本").foregroundStyle(.secondary) }
                if let error, !editing { Text(error).foregroundStyle(.red) }
            } footer: {
                Text("仅导入可信方案。只使用应用内置脚本，更新会保留个人词库和已编辑的配置。未安装方案时可直接输入英文。")
            }

            if let snapshot {
                Section("输入方案") {
                    Picker("默认方案", selection: $selection) {
                        Text("自动").tag("")
                        ForEach(order, id: \.self) { id in
                            Text(verbatim: title(id, snapshot)).tag(id)
                        }
                    }
                    ForEach(order, id: \.self) { id in
                        HStack {
                            Text(verbatim: title(id, snapshot))
                            Spacer()
                            Menu("调整方案", systemImage: "ellipsis.circle") {
                                Picker("输入语言", selection: language(id)) {
                                    Text("自动").tag("")
                                    Text("简体中文").tag("zh-Hans")
                                    Text("繁体中文").tag("zh-Hant")
                                    Text("粤语").tag("yue")
                                    Text("日语").tag("ja")
                                    Text("英语").tag("en")
                                }
                                Button("上移", systemImage: "arrow.up") { move(id, by: -1) }
                                    .disabled(id == order.first)
                                Button("下移", systemImage: "arrow.down") { move(id, by: 1) }
                                    .disabled(id == order.last)
                            }
                            .accessibilityValue(languageLabel(id))
                        }
                    }
                }
                .disabled(operation != nil)
                Section("编辑配置") {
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
                .disabled(operation != nil)
            }
        }
        .formStyle(.grouped)
        .navigationTitle("输入方案")
        .onAppear { refresh() }
        .fileImporter(isPresented: $importing, allowedContentTypes: [.zip]) { result in
            perform {
                let url = try result.get()
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                try await store.install(url)
            }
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
                    if let error { Text(error).foregroundStyle(.red) }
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
                    }
                    .visibilityPriority(.high)
                }
            }
            .interactiveDismissDisabled()
            #if os(macOS)
            .frame(minWidth: 440, minHeight: 340)
            #endif
        }
    }

    private func refresh() {
        snapshot = store.active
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

    private func perform(_ action: @escaping @MainActor () async throws -> Void) {
        guard operation == nil else { return }
        current = false
        error = nil
        operation = Task {
            defer { operation = nil }
            do {
                try await action()
                refresh()
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                switch error {
                case SchemeError.deploymentBusy: self.error = "另一个窗口正在部署方案，请稍后再试。"
                case SchemeError.invalidEdit: self.error = "配置已更新，请重新打开文件。"
                case SchemeError.updateUnavailable, is URLError: self.error = "下载失败，请检查网络或导入本地 ZIP。"
                default: self.error = "部署失败，请检查方案文件、YAML 格式和可用空间。"
                }
            }
        }
    }
}
