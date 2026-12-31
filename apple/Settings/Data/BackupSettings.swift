// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI
import UniformTypeIdentifiers

func transferMessage(_ error: Error) -> LocalizedStringKey {
    #if os(macOS)
    if error as? TransferError == .access, DeviceKeychain.personal.needsAuthorization {
        return "无法读取加密数据。请授权当前应用访问钥匙串。"
    }
    #endif
    return switch error {
    case TransferError.password: "请检查口令和备份文件是否完整。"
    case TransferError.conflict: "数据已更改，请重试。若持续冲突，请检查同步目录或 WebDAV 的强 ETag 支持。"
    case TransferError.access: "无法访问数据，请检查目录授权、凭据和学习权限。"
    case TransferError.tooLarge: "数据超出传输限制，请分批导出。"
    case TransferError.empty: "所选项目暂无数据。导出词库前请先生成本机 Rime 快照。"
    case TransferError.sensitive: "敏感内容不能保存为常用语。"
    case TransferError.invalid: "请检查文件格式或同步配置。"
    case is CancellationError: "已停止。"
    default: "操作未能完成，请检查文件、存储空间和网络连接。"
    }
}

private struct ArchiveDocument: Transferable {
    static let personal = UTType(filenameExtension: "fkb", conformingTo: .data) ?? .data
    static let snapshot = UTType(filenameExtension: "fuyaokeyboardbackup", conformingTo: .data) ?? .data
    let data: Data
    static var transferRepresentation: some TransferRepresentation {
        DataRepresentation(exportedContentType: personal) { $0.data }
        DataRepresentation(exportedContentType: snapshot) { $0.data }
    }
}

private extension ArchivePart {
    var title: LocalizedStringKey {
        switch self {
        case .clipboard: "剪贴板历史"
        case .phrases: "常用语"
        case .dictionaries: "Rime 词库快照"
        case .learning: "学习记录与上下文关联"
        case .vocabulary: "个人词库"
        case .associations: "上下文关联"
        }
    }
}

struct BackupSettings: View {
    @Environment(\.locale) private var locale
    let root: URL
    @State private var importing = false
    @State private var rimeOnly = false
    @State private var encrypt = true
    @State private var includeLearning = false
    @State private var password = ""
    @State private var confirm = ""
    @State private var selected: Set<ArchivePart> = [.phrases, .learning, .vocabulary]
    @State private var restoreParts = Set<ArchivePart>()
    @State private var preview: ArchivePreview?
    @State private var document: ArchiveDocument?
    @State private var showExporter = false
    @State private var showImporter = false
    @State private var showRestore = false
    @State private var status: LocalizedStringKey?
    @State private var busy = false

    init(root: URL, restoring: Bool = false) {
        self.root = root
        _importing = State(initialValue: restoring)
    }

    var body: some View {
        Form {
            Section {
                #if os(macOS)
                NavigationLink { SyncSettings(root: root) } label: {
                    Label("多设备同步", systemImage: "arrow.triangle.2.circlepath")
                }
                #else
                NavigationLink("多设备同步") { SyncSettings(root: root) }
                #endif
                Picker("操作", selection: $importing) {
                    Text("导出数据").tag(false)
                    Text("恢复数据").tag(true)
                }
                .pickerStyle(.segmented)
            }
            if importing { restoreForm } else { exportForm }
            if busy { ProgressView("正在处理备份").controlSize(.small) }
            if let status {
                Text(status)
                #if os(macOS)
                KeychainAccessButton(item: .personal) { self.status = nil }
                #endif
            }
        }
        .disabled(busy)
        .formStyle(.grouped)
        .navigationTitle("备份与同步")
        .onChange(of: importing) { clear() }
        .onChange(of: password) { if preview != nil { preview = nil } }
        .onDisappear { if !showExporter && !showImporter { clear() } }
        #if os(macOS)
        .modifier(MacImportDrop(title: "读取并校验这个备份？",
                                enabled: importing && !busy && !showImporter && !showRestore) { urls in
            if let url = urls.first { inspect(.success(url)) }
        })
        #endif
        .fileImporter(isPresented: $showImporter, allowedContentTypes: [.data]) { inspect($0) }
        .fileExporter(isPresented: $showExporter, item: document,
                      contentTypes: [rimeOnly ? ArchiveDocument.snapshot : ArchiveDocument.personal],
                      defaultFilename: rimeOnly ? "FuyaoKeyboard.fuyaokeyboardbackup" : "FuyaoKeyboard.fkb") { result in
            guard let bytes = document?.data else { return }
            document = nil
            do {
                let url = try result.get()
                perform {
                    try Self.withAccess(url) {
                        guard try url.resourceValues(forKeys: [.fileSizeKey]).fileSize == bytes.count,
                              try Data(contentsOf: url, options: .mappedIfSafe) == bytes else { throw TransferError.invalid }
                    }
                } receive: { status = "备份已保存并通过回读校验。" }
            } catch { status = transferMessage(error) }
        } onCancellation: {
            document = nil
        }
        .confirmationDialog("合并所选项目？恢复剪贴板历史会替换本机历史。", isPresented: $showRestore,
                            titleVisibility: .visible, presenting: preview) { review in
            Button("确认恢复", role: .destructive) {
                let parts = restoreParts
                let destination = root
                perform {
                    try review.restore(parts, root: destination)
                    if parts.contains(.dictionaries) { KeyboardStorage.defaults.set(true, forKey: "syncRime") }
                } receive: {
                    clear()
                    status = parts.contains(.dictionaries)
                        ? "已恢复所选项目。导入的词库快照将在下次 Rime 同步时合并。"
                        : "已恢复所选项目。"
                }
            }
        }
    }

    private func inspect(_ result: Result<URL, Error>) {
        guard importing, !busy else { return }
        preview = nil
        do {
            let url = try result.get()
            guard url.isFileURL else { throw TransferError.access }
            let archive = KeyboardArchive(root: root, password: password)
            perform {
                try Self.withAccess(url) { try archive.inspect(url) }
            } receive: { review in
                preview = review
                restoreParts = Set(review.counts.keys).subtracting([.clipboard])
            }
        } catch { status = transferMessage(error) }
    }

    private var exportForm: some View {
        Group {
            Section {
                Picker("格式", selection: $rimeOnly) {
                    Text("加密备份 (.fkb)").tag(false)
                    Text("Rime 词库备份").tag(true)
                }
                if rimeOnly {
                    Toggle("加密整个备份", isOn: $encrypt)
                    Toggle("附加加密学习记录与个人词库", isOn: $includeLearning)
                } else {
                    categories(ArchivePart.allCases.filter { $0 != .associations }, selection: $selected)
                }
            } footer: {
                if rimeOnly && !encrypt {
                    Text("兼容 ZIP 中的词库和文件名可以直接读取。请只分享给可信设备。")
                } else {
                    Text("按键校准、设备密钥及平台专属资源留在本机。")
                }
            }
            if !rimeOnly || encrypt || includeLearning {
                Section {
                    SecureField("恢复口令", text: $password)
                    SecureField("再次输入口令", text: $confirm)
                    #if os(macOS)
                    if !confirm.isEmpty && password != confirm {
                        Label("两次输入的口令不一致。", systemImage: "exclamationmark.circle")
                            .font(.callout).foregroundStyle(.secondary)
                    }
                    #endif
                } footer: {
                    Text("口令须为 12 至 256 个字符。手动备份不保存口令，遗失后无法恢复。")
                }
            }
            Button("生成并保存备份", systemImage: "square.and.arrow.up") {
                let archive = KeyboardArchive(root: root, password: password)
                let snapshot = rimeOnly, secure = encrypt, personal = includeLearning, parts = selected
                perform {
                    try snapshot ? archive.exportRime(encrypt: secure, includeLearning: personal) : archive.export(parts)
                } receive: { bytes in
                    document = ArchiveDocument(data: bytes)
                    showExporter = true
                }
            }
            #if os(macOS)
            .buttonStyle(.borderedProminent)
            .keyboardShortcut("s")
            #endif
            .disabled((!rimeOnly && selected.isEmpty) || ((!rimeOnly || encrypt || includeLearning) &&
                (!(12...256).contains(password.utf16.count) || password != confirm || !password.contains { !$0.isWhitespace })))
        }
    }

    private var restoreForm: some View {
        Group {
            Section {
                SecureField("恢复口令", text: $password)
                Button("选择备份并校验", systemImage: "doc") {
                    preview = nil
                    showImporter = true
                }
                #if os(macOS)
                .keyboardShortcut("o")
                #endif
            } footer: {
                #if os(macOS)
                Text("也可从访达拖入 .fkb 或 .fuyaokeyboardbackup 文件。未加密且不含学习附件的词库备份可以留空口令。")
                #else
                Text("支持 .fkb 和 .fuyaokeyboardbackup。未加密且不含学习附件的词库备份可以留空口令。")
                #endif
            }
            if let preview {
                Section("可恢复的项目") {
                    categories(ArchivePart.allCases.filter { preview.counts[$0] != nil }, selection: $restoreParts)
                    if !preview.skipped.isEmpty {
                        Text("已跳过平台专属或暂不支持的分类")
                        Text(verbatim: preview.skipped.sorted().map { name in
                            Bundle.main.localizedString(forKey: "archive." + name, value: name, table: nil,
                                                        localizations: [locale.language])
                        }.formatted(.list(type: .and).locale(locale))).foregroundStyle(.secondary)
                    }
                    Button("恢复所选项目") { showRestore = true }.disabled(restoreParts.isEmpty)
                }
            }
        }
    }

    private func categories(_ parts: [ArchivePart], selection: Binding<Set<ArchivePart>>) -> some View {
        ForEach(parts, id: \.self) { part in
            Toggle(isOn: Binding(get: { selection.wrappedValue.contains(part) }, set: { enabled in
                if enabled { selection.wrappedValue.insert(part) } else { selection.wrappedValue.remove(part) }
            })) {
                HStack {
                    Text(part.title)
                    if importing, let count = preview?.counts[part] { Text(count, format: .number).foregroundStyle(.secondary) }
                }
            }
            #if os(macOS)
            .toggleStyle(.checkbox)
            #endif
        }
    }

    private func clear() {
        preview = nil
        password = ""
        confirm = ""
        document = nil
        status = nil
    }

    private nonisolated static func withAccess<T>(_ url: URL, _ action: () throws -> T) rethrows -> T {
        let access = url.startAccessingSecurityScopedResource()
        defer { if access { url.stopAccessingSecurityScopedResource() } }
        return try action()
    }

    private func perform<T: Sendable>(_ work: @escaping @Sendable () throws -> T, receive: @escaping (T) -> Void) {
        guard !busy else { return }
        busy = true
        status = nil
        Task {
            defer { busy = false }
            do { receive(try await Task.detached(priority: .userInitiated, operation: work).value) }
            catch { status = transferMessage(error) }
        }
    }
}
