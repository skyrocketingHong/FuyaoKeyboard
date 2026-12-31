// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI

struct SyncSettings: View {
    let root: URL
    @State private var plan = SyncPlan()
    private enum Location { case rime, directory, webDAV }
    #if os(macOS)
    @State private var location = Location.rime
    @State private var installedName: String?
    private let pendingName: LocalizedStringKey = "设备名称尚未生效。请点“保存并立即同步”完成改名。"
    #else
    @State private var location = Location.directory
    #endif
    @State private var includeLearning = false
    @State private var folder = ""
    @State private var status: LocalizedStringKey?
    @State private var chooseFolder = false
    @State private var disconnect = false
    @State private var active = false
    private enum LoadState { case loading, ready, unavailable }
    @State private var loadState = LoadState.loading
    @State private var busy = false
    @State private var synchronizing = false
    @State private var operation: Task<Void, Never>?
    @AppStorage("personalLearning", store: KeyboardStorage.defaults) private var learning = false

    var body: some View {
        Form {
            switch loadState {
            case .loading:
                ProgressView("正在读取同步计划").controlSize(.small)
            case .unavailable:
                Section {
                    #if os(macOS)
                    if DeviceKeychain.sync.needsAuthorization {
                        Label("同步凭据需要授权", systemImage: "lock")
                        Text("授权后可读取原有同步计划，并恢复已启用的后台同步。")
                            .foregroundStyle(.secondary)
                        KeychainAccessButton(item: .sync) { Task { await loadPlan() } }
                    } else {
                        retryPlan
                    }
                    #else
                    retryPlan
                    #endif
                }
            case .ready:
                planEditor
            }
        }
        .formStyle(.grouped)
        .navigationTitle("多设备同步")
        .task {
            #if os(macOS)
            installedName = SyncPlan.currentRimeDeviceName(root: root)
            #endif
            if loadState == .loading { await loadPlan() }
        }
        .onDisappear { operation?.cancel() }
        .fileImporter(isPresented: $chooseFolder, allowedContentTypes: [.folder]) { result in
            do {
                let directory = try result.get()
                try plan.select(directory)
                folder = directory.path(percentEncoded: false)
            } catch { status = transferMessage(error) }
        }
        .confirmationDialog("断开后会删除本机连接凭据，已同步的文件仍保留在原目录。", isPresented: $disconnect,
                            titleVisibility: .visible) {
            Button("断开本机连接", role: .destructive) {
                guard !busy else { return }
                busy = true
                operation = Task {
                    defer { busy = false }
                    do {
                        try Task.checkCancellation()
                        try await SyncCoordinator.shared.disconnect()
                        plan = SyncPlan()
                        active = false
                        folder = ""
                        status = nil
                        try await BackupScheduler.update(root: root)
                    } catch { status = transferMessage(error) }
                }
            }
        }
    }

    @ViewBuilder private var retryPlan: some View {
        if let status { Text(status) }
        Button("重新读取同步计划", systemImage: "arrow.clockwise") { Task { await loadPlan() } }
    }

    @ViewBuilder private var planEditor: some View {
        Section {
            Picker("存储位置", selection: $location) {
                #if os(macOS)
                Text("Rime 同步目录").tag(Location.rime)
                #endif
                Text("共享目录").tag(Location.directory)
                Text("HTTPS WebDAV").tag(Location.webDAV)
            }
            #if os(macOS)
            if location == .rime {
                // Display the existing ID without pinning it in an unedited legacy plan.
                TextField("设备名称", text: Binding(
                    get: { plan.rimeDeviceName ?? installedName ?? "" },
                    set: { plan.rimeDeviceName = $0 }
                ), prompt: Text("自动生成"))
                .autocorrectionDisabled()
            }
            #endif
            if location != .rime { TextField("设备名称", text: $plan.label) }
            if location == .webDAV {
                TextField("HTTPS 目录地址", text: $plan.address)
                    .autocorrectionDisabled()
                    #if os(iOS)
                    .textInputAutocapitalization(.never)
                    .keyboardType(.URL)
                    #endif
                TextField("用户名", text: $plan.username)
                    .autocorrectionDisabled()
                    #if os(iOS)
                    .textInputAutocapitalization(.never)
                    #endif
                SecureField("应用密码", text: $plan.secret)
                Toggle("停用蜂窝和高费用网络", isOn: $plan.wifiOnly)
            } else {
                #if os(macOS)
                LabeledContent("共享目录") {
                    Button(folder.isEmpty ? LocalizedStringKey("选择…") : "更改…") { chooseFolder = true }
                }
                if !folder.isEmpty {
                    Label { Text(verbatim: folder).font(.callout.monospaced())
                        .textSelection(.enabled).privacySensitive().fixedSize(horizontal: false, vertical: true)
                    } icon: { Image(systemName: "folder") }
                    .foregroundStyle(.secondary)
                }
                #else
                Button("选择共享目录", systemImage: "folder") { chooseFolder = true }
                if !folder.isEmpty { Text(verbatim: folder).foregroundStyle(.secondary).textSelection(.enabled) }
                #endif
            }
            if location == .rime {
                Toggle("附加个人学习和排序模型", isOn: $includeLearning)
            }
            if location != .rime || includeLearning {
                SecureField("恢复口令", text: $plan.passphrase)
            }
        } footer: {
            if location == .rime {
                Text("选择与鼠须管共用的可信同步目录。明文词库快照保存在以设备名称命名的子目录中。")
                Text("留空沿用本机的 Rime 标识，首次使用时自动生成。点击“保存并立即同步”后改名，原目录和文件会保留。")
                if includeLearning {
                    Text("学习记录和个人排序模型单独加密，各台 Mac 使用相同的 12 至 256 个字符的恢复口令。")
                }
            } else {
                Text("各设备使用同一专用目录和 12 至 256 个字符的恢复口令。密码、口令和目录授权仅存放在本机钥匙串中。")
            }
        }
        .disabled(busy)
        Section {
            if location != .rime {
                Toggle("同时同步 Rime 词库快照", isOn: $plan.dictionaries)
            }
            Toggle("每 6 小时安排后台同步", isOn: $plan.scheduled)
            if let last = plan.lastSuccess {
                LabeledContent("上次成功同步") { Text(last, format: .dateTime) }
            }
        } footer: {
            if !learning { Label("请先在“个人学习”中开启个性化学习。", systemImage: "info.circle") }
            #if os(macOS)
            Text("系统会在设置应用运行时安排同步。")
            #else
            Text("后台同步时间由系统决定。")
            #endif
        }
        .disabled(busy)
        Section {
            if busy {
                #if os(macOS)
                MacTaskRow(title: "正在处理同步计划") { operation?.cancel() }
                #else
                ProgressView()
                Button("停止") { operation?.cancel() }
                #endif
                if synchronizing && location == .rime {
                    Text("正在等待本机词库。请切换到扶摇输入法并结束组字。")
                }
            } else {
                #if os(macOS)
                ViewThatFits(in: .horizontal) {
                    HStack { Spacer(); saveActions.fixedSize() }
                    VStack(alignment: .trailing, spacing: 8) { saveActions }
                }
                #else
                saveActions
                #endif
                if active { Button("断开本机连接", role: .destructive) { disconnect = true } }
            }
            if let status {
                Text(status)
                #if os(macOS)
                KeychainAccessButton(item: .sync) { self.status = nil }
                KeychainAccessButton(item: .personal) { self.status = nil }
                #endif
            }
        } footer: {
            if location == .rime {
                Text("同步时由输入法合并词库，不会替换方案。其他 Rime 客户端也需要执行同步。")
            } else {
                Text("同步会合并个人词库、学习记录与删除标记。请先收起键盘，避免同时修改。")
            }
        }
    }

    @ViewBuilder private var saveActions: some View {
        Button("保存计划") { save(now: false) }
            .disabled(plan.scheduled && !learning)
            #if os(macOS)
            .keyboardShortcut("s")
            #endif
        Button("保存并立即同步") { save(now: true) }
            .disabled(!learning)
            #if os(macOS)
            .keyboardShortcut(.return, modifiers: .command)
            .buttonStyle(.borderedProminent)
            #endif
    }

    private func loadPlan() async {
        let reschedule = loadState == .unavailable
        loadState = .loading
        status = nil
        do {
            let saved = try await SyncCoordinator.shared.plan()
            // A stale folder bookmark must be repairable without replacing
            // the loaded credentials with a new, empty plan.
            loadState = .ready
            if let saved {
                plan = saved
                active = true
                location = plan.folder == nil ? .webDAV : .directory
                #if os(macOS)
                if let learning = plan.rimeLearning {
                    location = .rime
                    includeLearning = learning
                }
                #endif
                folder = try plan.directory()?.path(percentEncoded: false) ?? ""
            }
            if reschedule { try await BackupScheduler.update(root: root) }
        } catch {
            if loadState == .loading { loadState = .unavailable }
            status = transferMessage(error)
        }
    }

    private func save(now: Bool) {
        guard loadState == .ready, !busy else { return }
        var value = plan
        value.rimeLearning = location == .rime ? includeLearning : nil
        #if os(macOS)
        if location == .rime, let name = value.rimeDeviceName?.trimmingCharacters(in: .whitespacesAndNewlines),
           !name.isEmpty {
            guard SyncPlan.validRimeDeviceName(name) else {
                status = "设备名称不能以点开头，也不能包含斜线、反斜线或冒号。请换一个简短的名称。"
                return
            }
            value.rimeDeviceName = name
        } else {
            value.rimeDeviceName = nil
        }
        #endif
        if location == .webDAV { value.folder = nil }
        else {
            guard value.folder != nil else { status = "请选择共享目录。"; return }
            value.address = ""
            value.username = ""
            value.secret = ""
        }
        busy = true
        status = nil
        operation = Task {
            defer {
                #if os(macOS)
                if now && location == .rime { installedName = SyncPlan.currentRimeDeviceName(root: root) }
                #endif
                synchronizing = false
                busy = false
            }
            do {
                try Task.checkCancellation()
                plan = try await SyncCoordinator.shared.save(value)
                active = true
                if now {
                    try Task.checkCancellation()
                    synchronizing = true
                    plan = try await SyncCoordinator.shared.run(root: root, background: false,
                                                                allowed: { BackupScheduler.allowed })
                }
                try await BackupScheduler.update(root: root)
                status = now ? "同步完成。" : "计划已保存。"
                #if os(macOS)
                if !now, location == .rime, let name = plan.rimeDeviceName, name != installedName {
                    status = pendingName
                }
                #endif
            } catch {
                #if os(macOS)
                if let failure = error as? RimeFolderError {
                    switch failure {
                    case .deviceNameConflict:
                        status = "同步目录中已有同名设备，请换一个设备名称。"
                    case .deviceNamePending:
                        status = pendingName
                    case .inputUnavailable, .mergeFailed:
                        status = "本机词库未完成同步。请确认已启用个性化学习，在非远程、非 Apple Intelligence 模式下切换到扶摇输入法后重试。"
                    }
                    return
                }
                #endif
                status = transferMessage(error)
            }
        }
    }
}
