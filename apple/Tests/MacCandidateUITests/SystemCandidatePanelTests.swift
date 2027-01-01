// SPDX-License-Identifier: LGPL-2.1-or-later
import Carbon
import Foundation
@preconcurrency import InputMethodKit
import Testing
@testable import KeyboardCore
@testable import MacCandidateUI

@Test func systemWindowChoicesRoundTripWithoutChangingTheFuyaoLayout() {
    var style = CandidateStyle()
    style.mode = .vertical
    style.material = .clear
    style[.columns] = 9
    let choices: [(CandidateStyle.Window, IMKCandidatePanelType?)] = [
        (.systemRow, IMKCandidatePanelType(kIMKSingleRowSteppingCandidatePanel)),
        (.systemColumn, IMKCandidatePanelType(kIMKSingleColumnScrollingCandidatePanel)),
        (.systemGrid, IMKCandidatePanelType(kIMKScrollingGridCandidatePanel)),
        (.fuyao, nil)
    ]
    for (choice, panelType) in choices {
        style.window = choice
        let restored = CandidateStyle.load(style.encoded)
        #expect(restored == style)
        #expect(restored.window == choice)
        #expect(restored.window.panelType == panelType)
    }
}

@Test func missingOrUnknownSystemWindowKeepsTheExistingSkin() throws {
    var style = CandidateStyle()
    style.mode = .paged
    style[.wordSize] = 21
    style[.glassTint] = 37
    var saved = try #require(JSONSerialization.jsonObject(with: style.encoded) as? [String: Any])
    for name: String? in [nil, "futureWindow"] {
        saved["windowName"] = name
        let restored = CandidateStyle.load(try JSONSerialization.data(withJSONObject: saved))
        #expect(restored.window == .fuyao)
        #expect(restored.mode == .paged)
        #expect(restored[.wordSize] == 21 && restored[.glassTint] == 37)
    }
}

@MainActor @Test func systemSelectionKeysUsePhysicalDigitsInDisplayOrder() {
    let keys = SystemCandidatePanel.selectionKeys
    #expect(keys == [kVK_ANSI_1, kVK_ANSI_2, kVK_ANSI_3, kVK_ANSI_4, kVK_ANSI_5,
                     kVK_ANSI_6, kVK_ANSI_7, kVK_ANSI_8, kVK_ANSI_9, kVK_ANSI_0])
    #expect(!keys.contains(kVK_ANSI_Keypad1))
}

@MainActor @Test func systemListRequiresMatchingCodePageAndWords() {
    let input = InputSession(fullAccess: false, sensitive: true, remote: false, clientID: nil,
                             defaults: .standard, root: .temporaryDirectory, source: { nil })
    #expect(SystemCandidateList(words: [], code: "", page: 0).matches(input))
    #expect(!SystemCandidateList(words: [], code: "shi", page: 0).matches(input))
    #expect(!SystemCandidateList(words: [], code: "", page: 1).matches(input))
    #expect(!SystemCandidateList(words: [Candidate(index: 7, text: "是")], code: "", page: 0).matches(input))
}

@Test func systemTokenPreservesDuplicateWordsAndSignedEngineIDs() throws {
    let words = [Candidate(index: 42, text: "是"), Candidate(index: -1000, text: "是"),
                 Candidate(index: Int.min, text: "四")]
    let list = SystemCandidateList(words: words, code: "shi", page: 2)
    #expect(list.labels.map(\.string) == words.map(\.text))
    for (label, word) in zip(list.labels, words) {
        let choice = try #require(SystemCandidateList.Choice(label))
        #expect(choice.token != nil)
        // IMK may close the window before reporting the selected candidate.
        let selected = list.resolve(choice, selectedID: NSNotFound) { _ in NSNotFound }
        #expect(selected == word)
    }
}

@Test func expiredOrMismatchedTokensCannotFallBackToTheCurrentSelection() throws {
    let words = [Candidate(index: 8, text: "时"), Candidate(index: 20, text: "市")]
    let previous = SystemCandidateList(words: words, code: "shi", page: 0)
    let current = SystemCandidateList(words: words, code: "shi", page: 0)
    let attributes = current.labels[0].attributes(at: 0, effectiveRange: nil)
    let mismatch = NSAttributedString(string: words[1].text, attributes: attributes)
    for label in [previous.labels[0], mismatch] {
        let choice = try #require(SystemCandidateList.Choice(label))
        let selected = current.resolve(choice, selectedID: 94) { _ in 94 }
        #expect(selected == nil)
    }
}

@Test func strippedSystemLabelsRequireBothTextAndOneUnambiguousNativeID() throws {
    let words = [Candidate(index: 13, text: "是"), Candidate(index: -1001, text: "是"),
                 Candidate(index: 0, text: "十")]
    let list = SystemCandidateList(words: words, code: "shi", page: 0)
    #expect(SystemCandidateList.Choice(nil) == nil)
    #expect(SystemCandidateList.Choice(NSAttributedString(string: "")) == nil)
    let plain = try #require(SystemCandidateList.Choice(NSAttributedString(string: "是")))
    let ids = [54, 827, 91]
    func identifier(_ label: NSAttributedString) -> Int {
        guard let slot = list.labels.firstIndex(of: label) else { return NSNotFound }
        return ids[slot]
    }
    #expect(list.resolve(plain, selectedID: 827, identifier: identifier) == words[1])
    #expect(list.resolve(plain, selectedID: 91, identifier: identifier) == nil)
    #expect(list.resolve(plain, selectedID: NSNotFound, identifier: identifier) == nil)
    let ambiguous = list.resolve(plain, selectedID: 54) { _ in 54 }
    #expect(ambiguous == nil)
}

@MainActor @Test func keypadSelectionUsesVisibleNativeIDsAndNeverMistakesAGridRowForACell() throws {
    for layout in [CandidateStyle.Window.systemColumn, .systemRow] {
        let type = try #require(layout.panelType)
        #expect(SystemCandidatePanel.line(for: 1, type: type) == 0)
        #expect(SystemCandidatePanel.line(for: 9, type: type) == 8)
        #expect(SystemCandidatePanel.line(for: 0, type: type) == 9)
        #expect(SystemCandidatePanel.line(for: 10, type: type) == nil)
    }
    let grid = try #require(CandidateStyle.Window.systemGrid.panelType)
    #expect(SystemCandidatePanel.line(for: 1, type: grid) == nil)
    let words = [Candidate(index: 7, text: "时"), Candidate(index: -1000, text: "是")]
    let list = SystemCandidateList(words: words, code: "shi", page: 1)
    let scrolled = list.word(for: 42) { $0 == list.labels[1] ? 42 : 8 }
    #expect(scrolled == words[1])
    #expect(list.word(for: 42, identifier: { _ in 42 }) == nil)
    #expect(list.word(for: NSNotFound, identifier: { _ in NSNotFound }) == nil)
}
