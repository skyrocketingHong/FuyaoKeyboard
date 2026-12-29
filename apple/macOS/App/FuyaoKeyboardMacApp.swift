import KeyboardCore
import SwiftUI

@main
struct FuyaoKeyboardMacApp: App {
    init() { BackupScheduler.register(root: KeyboardStorage.sharedRoot) }
    var body: some Scene {
        Window("Fuyao Keyboard", id: "keyboard") {
            SettingsRoot().frame(minWidth: 680, minHeight: 500)
        }
        .defaultSize(width: 860, height: 640)
        Settings {
            SettingsRoot().frame(minWidth: 680, idealWidth: 800, minHeight: 480, idealHeight: 580)
        }
    }
}
