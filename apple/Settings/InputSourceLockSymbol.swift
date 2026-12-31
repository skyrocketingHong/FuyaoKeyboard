// SPDX-License-Identifier: LGPL-2.1-or-later
#if os(macOS)
import SwiftUI

#if canImport(SFGiant) && !FUYAO_LOCAL_MAC
import SFGiant

extension SFSymbolExpression where Self == SFName {
    static var keyboardLock: SFAssetPair {
        SFAssetPair("keyboard.lock", fill: "keyboard.lock.fill", bundle: .main)
    }
}
#endif

extension Image {
    @MainActor
    static func inputSourceLock(filled: Bool = false) -> Image {
        #if canImport(SFGiant) && !FUYAO_LOCAL_MAC
        filled ? Image(sfGiant: .keyboardLock.fill) : Image(sfGiant: .keyboardLock)
        #else
        // Ad-hoc builds use the same catalog without loading a third-party framework.
        Image(filled ? "keyboard.lock.fill" : "keyboard.lock", bundle: .main)
        #endif
    }
}
#endif
