// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI

extension FocusedValues {
    @Entry var findKeyboardSetting: FocusState<Bool>.Binding?
}

struct KeyboardSettingsCommands: Commands {
    @FocusedValue(\.findKeyboardSetting) private var find
    @AppStorage(InterfaceLanguage.key, store: InterfaceLanguage.preferences) private var language = InterfaceLanguage.system

    var body: some Commands {
        CommandGroup(after: .sidebar) {
            Button(language.resolve("搜索设置")) { find?.wrappedValue = true }
                .keyboardShortcut("f")
                .disabled(find == nil)
        }
    }
}

struct MacProductHeader<Details: View>: View {
    @ViewBuilder let details: Details

    var body: some View {
        HStack(spacing: 12) {
            Image(nsImage: NSApplication.shared.applicationIconImage)
                .resizable().scaledToFit().frame(width: 60, height: 60)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 4) {
                Text(verbatim: KeyboardProduct.name).font(.title2.weight(.semibold))
                    .fixedSize(horizontal: false, vertical: true)
                details
            }
        }
        .padding(.vertical, 4)
    }
}

struct MacTaskRow: View {
    let title: LocalizedStringKey
    let cancel: () -> Void

    var body: some View {
        HStack(spacing: 8) {
            ProgressView().controlSize(.small)
            Text(title).fixedSize(horizontal: false, vertical: true)
            Spacer()
            Button("停止", action: cancel).keyboardShortcut(.cancelAction)
        }
    }
}

/// A drop from Finder follows the same verification and installation path
/// as the file picker. Never start a deployment while a file is being dragged.
struct MacImportDrop: ViewModifier {
    let title: LocalizedStringKey
    let enabled: Bool
    var maximum = 1
    let receive: ([URL]) -> Void

    @State private var targeted = false
    @State private var files = [URL]()
    @State private var invalid = false

    func body(content: Content) -> some View {
        content
            .dropDestination(for: URL.self, isEnabled: enabled) { urls, _ in
                guard enabled, files.isEmpty else { return }
                guard (1...maximum).contains(urls.count), urls.allSatisfy(\.isFileURL) else {
                    invalid = true
                    return
                }
                files = urls
            }
            .onDropSessionUpdated { session in
                targeted = enabled && (session.phase == .entering || session.phase == .active)
            }
            .overlay {
                if targeted {
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .strokeBorder(.tint, style: StrokeStyle(lineWidth: 2, dash: [5, 4]))
                        .padding(6).allowsHitTesting(false).accessibilityHidden(true)
                }
            }
            .alert(title, isPresented: Binding(get: { !files.isEmpty }, set: { if !$0 { files = [] } }),
                   presenting: files) { urls in
                Button("取消", role: .cancel) {}
                Button("导入") { if enabled { receive(urls) } }
            } message: { urls in
                Text(verbatim: urls.map(\.lastPathComponent).joined(separator: "\n"))
            }
            .alert("无法导入所选文件", isPresented: $invalid) { Button("好") {} }
    }
}
