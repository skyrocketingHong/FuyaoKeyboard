// SPDX-License-Identifier: LGPL-2.1-or-later
import Foundation
import KeyboardCore

/// macOS keyboard sources are distinct from Rime schemas and the IME's ASCII mode.
struct SourceOptions: Codable, Equatable {
    enum Behavior: String, Codable, CaseIterable {
        case locked, onActivation, remember
    }

    struct Rule: Codable, Equatable {
        var sourceID: String
        var behavior: Behavior = .locked
        // A temporary menu pin must not destroy a configured activation rule.
        struct Previous: Codable, Equatable {
            let sourceID: String
            let behavior: Behavior
        }
        var previous: Previous?
    }

    static let key = "macSourceOptions.v1"
    static let changed = Notification.Name("FuyaoKeyboard.InputSourceOptionsChanged")
    var enabled = true
    var defaultID = ""
    var rules: [String: Rule] = [:]
    var showIndicator = false
    var showOnActivation = false
    var showOnFocus = false
    var showCapsLock = true
    var showInMenuBar = false
    var style = SourceIndicatorStyle.compact
    var position = SourceIndicatorPosition.caret
    var duration = 1.0

    mutating func toggleLock(for app: String, source: String) {
        guard enabled, !app.isEmpty, !source.isEmpty else { return }
        if let rule = rules[app], rule.behavior == .locked {
            rules[app] = rule.previous.map { Rule(sourceID: $0.sourceID, behavior: $0.behavior) }
        } else {
            let previous = rules[app].map { Rule.Previous(sourceID: $0.sourceID, behavior: $0.behavior) }
            rules[app] = Rule(sourceID: source, previous: previous)
        }
    }

    static func load(_ data: Data?) -> Self {
        guard let data, var options = try? JSONDecoder().decode(Self.self, from: data) else { return Self() }
        if ![0.0, 0.5, 1, 2, 3].contains(options.duration) { options.duration = 1 }
        return options
    }

    static var current: Self { load(KeyboardStorage.defaults.data(forKey: key)) }

    func save() {
        guard let data = try? JSONEncoder().encode(self) else { return }
        KeyboardStorage.defaults.set(data, forKey: Self.key)
        // No application names or selected sources travel in a distributed notification.
        DistributedNotificationCenter.default().postNotificationName(Self.changed, object: nil, userInfo: nil,
                                                                    deliverImmediately: true)
    }
}

/// Remember only explicitly configured applications, for the lifetime of this
/// input method. Never substitute a different keyboard for a removed source.
struct SourceRules {
    private var recent: [String: String] = [:]
    private(set) var options: SourceOptions

    init(options: SourceOptions) { self.options = options }

    mutating func replace(_ next: SourceOptions) {
        recent = recent.filter { app, _ in options.rules[app] == next.rules[app] }
        options = next
    }

    mutating func record(_ source: String, for app: String) {
        guard options.enabled, options.rules[app]?.behavior == .remember else { return }
        recent[app] = source
    }

    func target(for app: String, current: String, enabled: Set<String>, activating: Bool) -> String? {
        guard options.enabled, !app.isEmpty, enabled.contains(current) else { return nil }
        let rule = options.rules[app]
        guard activating || rule?.behavior == .locked else { return nil }
        let preferred: String
        if rule?.behavior == .remember, let last = recent[app], enabled.contains(last) {
            preferred = last
        } else {
            preferred = rule?.sourceID ?? options.defaultID
        }
        guard !preferred.isEmpty, preferred != current, enabled.contains(preferred) else { return nil }
        return preferred
    }
}

/// Limit corrections when another utility continually switches the source back.
/// The first correction after an app activation is never suppressed.
struct SourceSwitchBudget {
    private var attempts = [ContinuousClock.Instant]()

    mutating func allow(at time: ContinuousClock.Instant) -> Bool {
        attempts.removeAll { $0.duration(to: time) >= .seconds(1) }
        guard attempts.count < 3 else { return false }
        attempts.append(time)
        return true
    }
}
