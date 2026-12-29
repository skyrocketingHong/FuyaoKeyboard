// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import SwiftUI
#if os(iOS)
import BackgroundTasks
#endif

/// Fit only in the containing mobile app. The extension records confirmed choices,
/// and iOS decides when to grant processing time after the app leaves the foreground.
@MainActor
enum PersonalTrainingScheduler {
    #if os(iOS)
    private static var identifier: String { (Bundle.main.bundleIdentifier ?? "FuyaoKeyboard") + ".learning" }

    static func register() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: identifier, using: .main) { task in
            MainActor.assumeIsolated {
                let operation = Task(priority: .background) {
                    let success: Bool
                    do {
                        try await PersonalRanking(root: KeyboardStorage.sharedRoot).trainWhenIdle()
                        success = true
                    } catch { success = false }
                    await schedule(delay: 21_600)
                    task.setTaskCompleted(success: success)
                }
                task.expirationHandler = { operation.cancel() }
            }
        }
    }

    static func schedule(delay: TimeInterval = 1800) async {
        let scheduler = BGTaskScheduler.shared
        guard PersonalRanking.automaticAllowed else {
            scheduler.cancel(taskRequestWithIdentifier: identifier)
            return
        }
        let request = BGProcessingTaskRequest(identifier: identifier)
        request.requiresExternalPower = false
        request.requiresNetworkConnectivity = false
        request.earliestBeginDate = .now.addingTimeInterval(delay)
        // A refused background request still leaves the foreground idle opportunity.
        try? await scheduler.submitTaskRequest(request)
    }
    #endif
}

struct PersonalTrainingLifecycle: ViewModifier {
    @Environment(\.scenePhase) private var phase
    @AppStorage("personalLearning", store: KeyboardStorage.defaults) private var learning = false
    @AppStorage(PersonalRanking.automaticKey, store: KeyboardStorage.defaults) private var automatic = true
    @AppStorage("remoteInput", store: KeyboardStorage.defaults) private var remote = false

    func body(content: Content) -> some View {
        let allowed = learning && automatic && !remote
        content
            #if os(iOS)
            .task(id: allowed) { await PersonalTrainingScheduler.schedule() }
            #endif
            .task(id: allowed && phase == .active, priority: .background) {
                guard allowed, phase == .active else { return }
                do {
                    try await Task.sleep(for: .seconds(45))
                    try await PersonalRanking(root: KeyboardStorage.sharedRoot).trainWhenIdle()
                } catch { /* The next idle period can retry without blocking input. */ }
            }
    }
}
