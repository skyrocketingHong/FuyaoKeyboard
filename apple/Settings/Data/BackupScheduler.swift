// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import KeyboardCore
#if os(iOS)
import BackgroundTasks
#endif

@MainActor
enum BackupScheduler {
    nonisolated static var allowed: Bool { KeyboardStorage.defaults.bool(forKey: "personalLearning") }
    private static var identifier: String { (Bundle.main.bundleIdentifier ?? "FuyaoKeyboard") + ".sync" }
    #if os(macOS)
    private static var activity: NSBackgroundActivityScheduler?
    #endif

    static func register(root: URL) {
        #if os(iOS)
        BGTaskScheduler.shared.register(forTaskWithIdentifier: identifier, using: .main) { task in
            MainActor.assumeIsolated {
                let operation = Task {
                    let success = await run(root: root)
                    try? await update(root: root)
                    task.setTaskCompleted(success: success)
                }
                task.expirationHandler = { operation.cancel() }
            }
        }
        #endif
        Task { try? await update(root: root) }
    }

    static func update(root: URL) async throws {
        let plan = try await SyncCoordinator.shared.plan()
        #if os(iOS)
        BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: identifier)
        guard let plan, plan.scheduled else { return }
        let request = BGProcessingTaskRequest(identifier: identifier)
        request.requiresNetworkConnectivity = plan.folder == nil
        request.earliestBeginDate = max(.now.addingTimeInterval(1800), (plan.lastSuccess ?? .now).addingTimeInterval(21_600))
        try await BGTaskScheduler.shared.submitTaskRequest(request)
        #else
        activity?.invalidate()
        activity = nil
        guard plan?.scheduled == true else { return }
        let timer = NSBackgroundActivityScheduler(identifier: identifier)
        timer.repeats = true
        timer.interval = 21_600
        timer.tolerance = 1_800
        timer.schedule { finish in
            Task {
                let success = await run(root: root)
                finish(success ? .finished : .deferred)
            }
        }
        activity = timer
        #endif
    }

    private static func run(root: URL) async -> Bool {
        do {
            _ = try await SyncCoordinator.shared.run(root: root, background: true, allowed: { allowed })
            return true
        } catch { return false }
    }
}
