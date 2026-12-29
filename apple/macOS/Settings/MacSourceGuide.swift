// SPDX-License-Identifier: LGPL-2.1-or-later
import Carbon
import Security
import SwiftUI
import UniformTypeIdentifiers

struct MacSourceGuide: View {
    private enum Status { case checking, missing, registered, enabled, failed }
    @Environment(\.scenePhase) private var phase
    @State private var status = Status.checking
    @State private var choosing = false

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            switch status {
            case .checking:
                ProgressView("正在检查输入源")
            case .enabled:
                Label("输入源已启用", systemImage: "checkmark.circle.fill")
            case .registered:
                Label("注册完成，请在系统设置中添加输入源。", systemImage: "keyboard")
            case .missing, .failed:
                if status == .failed {
                    Label("注册失败，请检查输入法版本和路径。", systemImage: "exclamationmark.triangle")
                        .foregroundStyle(.red)
                }
                Text("运行 Mac 安装包即可同时安装设置应用和输入法。若已手动安装，请选择输入法应用。")
                Button("选择并注册输入法…", systemImage: "folder") { choosing = true }
                Text(verbatim: "~/Library/Input Methods/\n/Library/Input Methods/")
                    .font(.callout.monospaced()).foregroundStyle(.secondary).textSelection(.enabled)
            }
            Link(destination: URL(string: "x-apple.systempreferences:com.apple.Keyboard-Settings.extension")!) {
                Label("打开键盘设置", systemImage: "keyboard")
            }
        }
        .task { await refresh() }
        .onChange(of: phase) { if phase == .active { status = currentStatus() } }
        .fileImporter(isPresented: $choosing, allowedContentTypes: [.applicationBundle]) { result in
            guard case let .success(url) = result else { return }
            let access = url.startAccessingSecurityScopedResource()
            defer { if access { url.stopAccessingSecurityScopedResource() } }
            register(url)
        }
    }

    private var identifier: String? { Bundle.main.bundleIdentifier.map { $0 + ".inputmethod" } }

    private func currentStatus() -> Status {
        guard let identifier else { return .failed }
        let filter = [kTISPropertyInputSourceID as String: identifier] as CFDictionary
        for all in [false, true] {
            if let list = TISCreateInputSourceList(filter, all)?.takeRetainedValue(), CFArrayGetCount(list) > 0 {
                return all ? .registered : .enabled
            }
        }
        return .missing
    }

    private func register(_ url: URL) {
        guard let identifier, let bundle = Bundle(url: url), bundle.bundleIdentifier == identifier,
              bundle.object(forInfoDictionaryKey: "TISInputSourceID") as? String == identifier,
              TISRegisterInputSource(url as CFURL) == noErr else {
            status = .failed
            return
        }
        let updated = currentStatus()
        status = updated == .missing ? .failed : updated
    }

    private func refresh() async {
        let state = currentStatus()
        guard state == .missing, let identifier else { status = state; return }
        let name = identifier.hasSuffix(".beta.mac.inputmethod") ? "FuyaoInputMethod Beta.app" : "FuyaoInputMethod.app"
        let url = URL(filePath: "/Library/Input Methods", directoryHint: .isDirectory).appending(path: name)
        guard await Self.matchesInstalledPair(url, identifier: identifier) else { status = .missing; return }
        guard !Task.isCancelled, !choosing else { return }
        register(url)
    }

    // Only auto-register the matching signed companion in the package's system
    // location. A manual installation remains an explicit file-picker action.
    @concurrent private static func matchesInstalledPair(_ url: URL, identifier: String) async -> Bool {
        guard let companion = Bundle(url: url), companion.bundleIdentifier == identifier,
              let build = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String,
              companion.object(forInfoDictionaryKey: "CFBundleVersion") as? String == build else { return false }
        var app: SecStaticCode?
        var ime: SecStaticCode?
        var info: CFDictionary?
        guard SecStaticCodeCreateWithPath(Bundle.main.bundleURL as CFURL, [], &app) == errSecSuccess, let app,
              SecCodeCopySigningInformation(app, SecCSFlags(rawValue: kSecCSSigningInformation), &info) == errSecSuccess,
              let signing = info as? [String: Any],
              identifier.wholeMatch(of: /[A-Za-z0-9.-]+/) != nil,
              SecStaticCodeCreateWithPath(url as CFURL, [], &ime) == errSecSuccess, let ime else { return false }
        let rule: String
        if let team = signing[kSecCodeInfoTeamIdentifier as String] as? String {
            guard team.wholeMatch(of: /[A-Z0-9]{10}/) != nil else { return false }
            rule = "anchor apple generic and identifier \"\(identifier)\" and certificate leaf[subject.OU] = \"\(team)\""
        } else {
            // The local installer has no team. Only its exact input method,
            // pinned in the sealed settings app before signing, may register.
            guard let flags = signing[kSecCodeInfoFlags as String] as? UInt32,
                  SecCodeSignatureFlags(rawValue: flags).contains(.adhoc),
                  SecStaticCodeCheckValidity(app, [], nil) == errSecSuccess,
                  let hash = Bundle.main.object(forInfoDictionaryKey: "FuyaoLocalInputMethodCDHash") as? String,
                  hash.wholeMatch(of: /[0-9a-f]{40}/) != nil else { return false }
            rule = "identifier \"\(identifier)\" and cdhash H\"\(hash)\""
        }
        var requirement: SecRequirement?
        guard SecRequirementCreateWithString(rule as CFString, [], &requirement) == errSecSuccess, let requirement else {
            return false
        }
        return SecStaticCodeCheckValidity(ime, [], requirement) == errSecSuccess
    }
}
