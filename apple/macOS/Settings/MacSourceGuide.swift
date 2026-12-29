// SPDX-License-Identifier: LGPL-2.1-or-later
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
            case .enabled:
                Label("输入源已启用", systemImage: "checkmark.circle.fill")
            case .registered:
                Label("注册完成，请在系统设置中添加输入源。", systemImage: "keyboard")
            case .missing, .mismatch, .unlisted, .failed:
                if let warning {
                    Label { Text(warning).fixedSize(horizontal: false, vertical: true) } icon: {
                        Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.orange)
                    }
                    Button("重新检查输入源", systemImage: "arrow.clockwise") { status = .checking }
                } else {
                    Text("运行 Mac 安装包即可同时安装设置应用和输入法。若已手动安装，请选择输入法应用。")
                }
                Button("选择并注册输入法…", systemImage: "folder") { choosing = true }
                Text(verbatim: "~/Library/Input Methods/\n/Library/Input Methods/")
                    .font(.callout.monospaced()).foregroundStyle(.secondary).textSelection(.enabled)
            }
            Link(destination: URL(string: "x-apple.systempreferences:com.apple.Keyboard-Settings.extension")!) {
                Label("打开键盘设置", systemImage: "keyboard")
            }
        }
        .task(id: status == .checking) {
            guard status == .checking else { return }
            let result = await registration.register(selected: selected)
            guard !Task.isCancelled else { return }
            selected = nil
            status = result
        }
        .onChange(of: phase) {
            guard phase == .active, status != .checking else { return }
            let current = registration.currentStatus()
            if current != .missing || warning == nil { status = current }
        }
        .fileImporter(isPresented: $choosing, allowedContentTypes: [.applicationBundle]) { result in
            guard case let .success(url) = result else { return }
            selected = url
            status = .checking
        }
    }

    private var warning: LocalizedStringKey? {
        switch status {
        case .mismatch: "输入法与设置应用不匹配。请用同一个安装包更新两者。"
        case .unlisted: "macOS 尚未列出此输入源。请重新检查，若仍未出现，请注销后重新登录。"
        case .failed(let code): "macOS 未能注册输入法（错误码 \(String(code))）。请检查安装位置。"
        default: nil
        }
    }
}
