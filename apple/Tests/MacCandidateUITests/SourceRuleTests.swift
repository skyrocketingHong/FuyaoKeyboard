// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import KeyboardCore
import Testing
@testable import MacCandidateUI

private let keyboards: Set<String> = ["latin", "chinese", "other"]

@Test func lockedAndActivationRulesRespectTheUsersChoice() {
    var options = SourceOptions()
    options.defaultID = "latin"
    options.rules["editor"] = .init(sourceID: "chinese")
    options.rules["terminal"] = .init(sourceID: "latin", behavior: .onActivation)
    var policy = SourceRules(options: options)
    for activating in [false, true] {
        #expect(policy.target(for: "editor", current: "latin", enabled: keyboards, activating: activating) == "chinese")
        #expect(policy.target(for: "editor", current: "chinese", enabled: keyboards, activating: activating) == nil)
        #expect(policy.target(for: "terminal", current: "other", enabled: keyboards, activating: activating) ==
                (activating ? "latin" : nil))
        #expect(policy.target(for: "unlisted", current: "chinese", enabled: keyboards, activating: activating) ==
                (activating ? "latin" : nil))
    }
    options.enabled = false
    policy.replace(options)
    #expect(policy.target(for: "editor", current: "latin", enabled: keyboards, activating: true) == nil)
    #expect(policy.target(for: "unlisted", current: "chinese", enabled: keyboards, activating: true) == nil)
}

@Test func disabledSourcesNeverFallThroughToAnUnrelatedDefault() {
    var options = SourceOptions()
    options.defaultID = "other"
    options.rules["editor"] = .init(sourceID: "removed")
    let policy = SourceRules(options: options)
    #expect(policy.target(for: "editor", current: "latin", enabled: keyboards, activating: true) == nil)
    #expect(policy.target(for: "", current: "latin", enabled: keyboards, activating: true) == nil)
    #expect(policy.target(for: "another", current: "removed", enabled: keyboards, activating: true) == nil)
}

@Test func rememberedChoicesAreLocalToOneAppAndExpireWhenItsRuleChanges() {
    var options = SourceOptions()
    options.rules["editor"] = .init(sourceID: "latin", behavior: .remember)
    options.rules["mail"] = .init(sourceID: "latin", behavior: .remember)
    var policy = SourceRules(options: options)
    policy.record("chinese", for: "editor")
    options.showIndicator = true
    policy.replace(options)
    #expect(policy.target(for: "editor", current: "other", enabled: keyboards, activating: true) == "chinese")
    #expect(policy.target(for: "editor", current: "other", enabled: ["other", "latin"], activating: true) == "latin")
    #expect(policy.target(for: "mail", current: "other", enabled: keyboards, activating: true) == "latin")
    #expect(policy.target(for: "editor", current: "other", enabled: keyboards, activating: false) == nil)
    options.rules["editor"] = nil
    policy.replace(options)
    options.rules["editor"] = options.rules["mail"]
    policy.replace(options)
    #expect(policy.target(for: "editor", current: "other", enabled: keyboards, activating: true) == "latin")
}

@Test func indicatorAndSwitchingAreOptInAndOptionsRoundTrip() throws {
    var options = SourceOptions.load(nil)
    #expect(options.rules.isEmpty && options.defaultID.isEmpty && !options.showIndicator && !options.showInMenuBar)
    options.style = .detailed
    options.position = .bottom
    options.duration = 0
    options.rules["app"] = .init(sourceID: "latin", behavior: .locked)
    #expect(try SourceOptions.load(JSONEncoder().encode(options)) == options)
    options.duration = -100
    #expect(try SourceOptions.load(JSONEncoder().encode(options)).duration == 1)
    #expect(SourceOptions.load(Data("bad".utf8)) == SourceOptions())
}

@MainActor @Test func nativeMenuSymbolsAndEnabledSourcesResolve() {
    let names = InputMode.allCases.map { MenuSymbol.mode($0) } + CandidateFilter.allCases.map { MenuSymbol.filter($0) }
    for name in names + ["character.cursor.ibeam", "keyboard.badge.ellipsis", "abc", "character.bubble"] {
        #expect(NSImage(systemSymbolName: name, accessibilityDescription: nil) != nil)
    }
    let sources = MacInputSource.available
    #expect(Set(sources.map(\.id)).count == sources.count)
    for source in sources {
        let badge = source.content(english: false, locked: true, capsLock: false)
        #expect(!badge.glyph.isEmpty && !badge.title.isEmpty && badge.locked)
    }
}

@Test func removingAMenuLockRestoresTheExistingRule() {
    var options = SourceOptions()
    let original = SourceOptions.Rule(sourceID: "latin", behavior: .remember)
    options.rules["mail"] = original
    options.toggleLock(for: "mail", source: "chinese")
    #expect(options.rules["mail"]?.behavior == .locked && options.rules["mail"]?.sourceID == "chinese")
    options.toggleLock(for: "mail", source: "chinese")
    #expect(options.rules["mail"] == original)
    options.toggleLock(for: "editor", source: "latin")
    options.toggleLock(for: "editor", source: "latin")
    #expect(options.rules["editor"] == nil)
    options.enabled = false
    options.toggleLock(for: "mail", source: "chinese")
    #expect(options.rules["mail"] == original && !options.enabled)
}

@Test func conflictingSwitchersHaveABoundedCorrectionRate() {
    var budget = SourceSwitchBudget()
    let start = ContinuousClock.now
    let allowed = [0, 5, 100, 200, 1000].map { delta in
        budget.allow(at: start.advanced(by: .milliseconds(delta)))
    }
    #expect(allowed == [true, true, true, false, true])
}
