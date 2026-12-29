import KeyboardCore
import SwiftUI

@main
struct FuyaoKeyboardApp: App {
    init() {
        BackupScheduler.register(root: KeyboardStorage.sharedRoot)
        PersonalTrainingScheduler.register()
    }
    var body: some Scene {
        WindowGroup { SettingsRoot() }
    }
}
