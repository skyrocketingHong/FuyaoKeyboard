import KeyboardCore
import SwiftUI

@main
struct FuyaoKeyboardApp: App {
    init() { BackupScheduler.register(root: KeyboardStorage.sharedRoot) }
    var body: some Scene {
        WindowGroup { SettingsRoot() }
    }
}
