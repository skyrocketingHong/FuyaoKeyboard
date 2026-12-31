import KeyboardCore
import SwiftUI

@main
struct FuyaoKeyboardMacApp: App {
    init() { BackupScheduler.register(root: KeyboardStorage.sharedRoot) }
    var body: some Scene {
        Window(KeyboardProduct.name, id: "keyboard") {
            SettingsRoot().frame(minWidth: 680, minHeight: 500)
        }
        .defaultSize(width: 900, height: 660)
        .windowToolbarStyle(.unified)
        .commands {
            SidebarCommands()
            KeyboardSettingsCommands()
        }
        Settings {
            SettingsRoot(preferencesWindow: true).frame(minWidth: 680, idealWidth: 800, minHeight: 480, idealHeight: 580)
        }
        .windowToolbarStyle(.unified)
    }
}
