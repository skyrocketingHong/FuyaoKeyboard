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
