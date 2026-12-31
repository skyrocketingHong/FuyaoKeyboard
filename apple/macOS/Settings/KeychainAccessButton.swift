// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI

/// Present recovery only after a silent access failed. Never replay a write,
/// deletion, import or network transfer on the user's behalf.
struct KeychainAccessButton: View {
    let item: DeviceKeychain
    var authorized: () -> Void
    @State private var requesting = false
    @State private var failed = false

    var body: some View {
        if item.needsAuthorization || requesting || failed {
            Button(item == .personal ? LocalizedStringKey("授权访问个人数据…") : "授权访问同步凭据…",
                   systemImage: "key") {
                requesting = true
                failed = false
                Task {
                    defer { requesting = false }
                    do {
                        try await item.authorize()
                        authorized()
                    } catch { failed = true }
                }
            }
            .disabled(requesting)
            if failed {
                Text("钥匙串仍需授权。仅当信任当前应用时，才在系统提示中选择“始终允许”。")
                    .foregroundStyle(.secondary)
            }
        }
    }
}
