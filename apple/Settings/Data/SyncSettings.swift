// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI

struct SyncSettings: View {
    let root: URL
    @State private var plan = SyncPlan()
    private enum Location { case rime, directory, webDAV }
    #if os(macOS)
    @State private var location = Location.rime
    #else
    @State private var location = Location.directory
    #endif
    @State private var includeLearning = false
    @State private var folder = ""
    @State private var status: LocalizedStringKey?
    @State private var chooseFolder = false
    @State private var disconnect = false
    @State private var active = false
    @State private var busy = false
    @State private var operation: Task<Void, Never>?
    @AppStorage("personalLearning", store: KeyboardStorage.defaults) private var learning = false

    var body: some View {
        Form {
            Section {
                Picker("存储位置", selection: $location) {
                    #if os(macOS)
                    Text("Rime 同步目录").tag(Location.rime)
                    #endif
                    Text("共享目录").tag(Location.directory)
                    Text("HTTPS WebDAV").tag(Location.webDAV)
                }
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
                    Button("选择共享目录", systemImage: "folder") { chooseFolder = true }
                    if !folder.isEmpty { Text(verbatim: folder).foregroundStyle(.secondary).textSelection(.enabled) }
                }
                if location == .rime {
                    Toggle("附加个人学习和排序模型", isOn: $includeLearning)
                }
                if location != .rime || includeLearning {
                    SecureField("恢复口令", text: $plan.passphrase)
                }
            } footer: {
                if location == .rime {
                    Text("选择与鼠须管相同的同步根目录。各设备按安装标识保存明文词库快照，请仅选择可信目录。")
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
                if !learning { Text("请先在“个人学习”中开启个性化学习。") }
                #if os(macOS)
                Text("系统会在设置应用运行时安排同步。")
                #else
                Text("后台同步时间由系统决定。")
                #endif
            }
            .disabled(busy)
            Section {
                if busy {
                    ProgressView()
                    if location == .rime {
                        Text("正在等待本机词库。请切换到扶摇输入法并结束组字。")
                    }
                    Button("停止") { operation?.cancel() }
                } else {
                    Button("保存计划") { save(now: false) }
                        .disabled(plan.scheduled && !learning)
                    Button("保存并立即同步") { save(now: true) }.disabled(!learning)
                    if active { Button("断开本机连接", role: .destructive) { disconnect = true } }
                }
                if let status { Text(status) }
            } footer: {
                if location == .rime {
                    Text("同步时由输入法合并词库，不会替换方案和设备标识。其他 Rime 客户端也需要执行同步。")
                } else {
                    Text("同步会合并个人词库、学习记录与删除标记。请先收起键盘，避免同时修改。")
                }
            }
        }
        .formStyle(.grouped)
        .navigationTitle("多设备同步")
        .task {
            do {
                if let saved = try await SyncCoordinator.shared.plan() {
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
            } catch { status = transferMessage(error) }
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
                operation = Task {
                    do {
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

    private func save(now: Bool) {
        var value = plan
        value.rimeLearning = location == .rime ? includeLearning : nil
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
            defer { busy = false }
            do {
                plan = try await SyncCoordinator.shared.save(value)
                active = true
                if now {
                    plan = try await SyncCoordinator.shared.run(root: root, background: false,
                                                                allowed: { BackupScheduler.allowed })
                }
                try await BackupScheduler.update(root: root)
                status = now ? "同步完成。" : "计划已保存。"
            } catch {
                #if os(macOS)
                if error is RimeFolderError {
                    status = "本机词库未完成同步。请确认已启用个性化学习，在非远程、非 Apple Intelligence 模式下切换到扶摇输入法后重试。"
                    return
                }
                #endif
                status = transferMessage(error)
            }
        }
    }
}
