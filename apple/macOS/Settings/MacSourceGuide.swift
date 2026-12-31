// SPDX-License-Identifier: LGPL-2.1-or-later
import Carbon
import SwiftUI
import UniformTypeIdentifiers

struct MacSourceGuide: View {
    private let registration = MacSourceRegistration(settings: .main)
    @Environment(\.scenePhase) private var phase
    @State private var status = MacSourceRegistration.Status.checking
    @State private var choosing = false
    @State private var selected: URL?

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            switch status {
            case .checking:
                ProgressView("正在检查输入源")
            case .enabling:
                ProgressView("正在添加输入源")
            case .enabled:
                Label("输入源已启用", systemImage: "checkmark.circle.fill")
            case .confirmMode:
                Text("请在输入法菜单中确认是否有“\(KeyboardProduct.name)”。若菜单中没有，请在键盘设置中移除此输入源，再从简体中文中添加一次。")
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            case .registered, .enableFailed, .awaitingApproval:
                if case let .enableFailed(code) = status {
                    Label("macOS 未能启用输入源（错误码 \(String(code))）。", systemImage: "exclamationmark.triangle")
                }
                if status != .awaitingApproval {
                    Button("添加到输入源", systemImage: "plus.circle") { status = .enabling }
                        .buttonStyle(.borderedProminent)
                }
                Text("若 macOS 要求确认，请在键盘设置中点按输入源旁的“编辑”，再点按加号，在简体中文中添加“\(KeyboardProduct.name)”。")
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
                if status == .awaitingApproval {
                    Button("重新检查输入源", systemImage: "arrow.clockwise") { status = .checking }
                }
            case .missing, .mismatch, .unlisted, .failed, .duplicate:
                if let warning {
                    Label { Text(warning).fixedSize(horizontal: false, vertical: true) } icon: {
                        Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.orange)
                    }
                    Button("重新检查输入源", systemImage: "arrow.clockwise") { status = .checking }
                } else {
                    Text("运行 Mac 安装包即可同时安装设置应用和输入法。若已手动安装，请选择输入法应用。")
                }
                if status != .duplicate {
                    Button("选择并注册输入法…", systemImage: "folder") { choosing = true }
                }
                Text(verbatim: "~/Library/Input Methods/\n/Library/Input Methods/")
                    .font(.callout.monospaced()).foregroundStyle(.secondary).textSelection(.enabled)
            }
            Link(destination: URL(string: "x-apple.systempreferences:com.apple.Keyboard-Settings.extension")!) {
                Label("打开键盘设置", systemImage: "keyboard")
            }
        }
        .task(id: status) {
            switch status {
            case .checking, .enabling:
                let result = await registration.register(selected: selected, enable: status == .enabling)
                guard !Task.isCancelled else { return }
                if result != .registered { selected = nil }
                status = result
            case .awaitingApproval:
                // Settings can take time to publish a user-approved source.
                for _ in 0..<60 {
                    do { try await Task.sleep(for: .seconds(1)) } catch { return }
                    let current = registration.currentStatus()
                    if current == .enabled || current == .duplicate { status = current; return }
                }
            default: break
            }
        }
        .onChange(of: phase) {
            if phase == .active, status != .confirmMode { checkStatus() }
        }
        .onReceive(DistributedNotificationCenter.default().publisher(
            for: Notification.Name(kTISNotifyEnabledKeyboardInputSourcesChanged as String)
        )) { _ in
            checkStatus()
        }
        .fileImporter(isPresented: $choosing, allowedContentTypes: [.applicationBundle]) { result in
            guard case let .success(url) = result else { return }
            selected = url
            status = .checking
        }
    }

    private func checkStatus() {
        guard status != .checking, status != .enabling else { return }
        let current = registration.currentStatus()
        if current == .registered, status == .awaitingApproval { return }
        if current != .missing || warning == nil { status = current }
    }

    private var warning: LocalizedStringKey? {
        switch status {
        case .duplicate: "检测到重复的输入源。请检查下列两个目录中是否有同一输入法的副本或符号链接，处理后重新打开系统设置。"
        case .mismatch: "输入法与设置应用不匹配。请用同一个安装包更新两者。"
        case .unlisted: "macOS 尚未列出此输入源。请重新检查，若仍未出现，请注销后重新登录。"
        case .failed(let code): "macOS 未能注册输入法（错误码 \(String(code))）。请检查安装位置。"
        default: nil
        }
    }
}
