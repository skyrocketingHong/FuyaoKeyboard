// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import Carbon
@preconcurrency import InputMethodKit
import KeyboardCore

extension CandidateStyle.Window {
    var panelType: IMKCandidatePanelType? {
        switch self {
        case .fuyao: nil
        case .systemRow: IMKCandidatePanelType(kIMKSingleRowSteppingCandidatePanel)
        case .systemColumn: IMKCandidatePanelType(kIMKSingleColumnScrollingCandidatePanel)
        case .systemGrid: IMKCandidatePanelType(kIMKScrollingGridCandidatePanel)
        }
    }
}

/// A displayed string is not an engine ID. Two candidates may have the same
/// spelling, and reranking may replace a candidate without changing the code.
struct SystemCandidateList {
    private static let token = NSAttributedString.Key("FuyaoCandidateToken")

    struct Choice: Sendable {
        let text: String
        let token: String?

        init?(_ value: NSAttributedString?) {
            guard let value, value.length > 0 else { return nil }
            text = value.string
            token = value.attribute(SystemCandidateList.token, at: 0, effectiveRange: nil) as? String
        }
    }

    let words: [Candidate]
    let labels: [NSAttributedString]
    let code: String
    let page: Int
    private let revision = UUID().uuidString

    init(words: [Candidate], code: String, page: Int) {
        self.words = words
        self.code = code
        self.page = page
        let revision = self.revision
        labels = words.enumerated().map { index, word in
            NSAttributedString(string: word.text, attributes: [Self.token: "\(revision).\(index)"])
        }
    }

    @MainActor func matches(_ input: InputSession) -> Bool {
        code == input.rawInput && page == input.page && words == input.candidates
    }

    func resolve(_ choice: Choice, selectedID: Int, identifier: (NSAttributedString) -> Int) -> Candidate? {
        if let token = choice.token {
            guard let slot = words.indices.first(where: { "\(revision).\($0)" == token }),
                  words[slot].text == choice.text else { return nil }
            return words[slot]
        }
        // Some clients strip custom attributes. Only accept an unambiguous
        // match to the framework's selection in the currently displayed list.
        guard let word = word(for: selectedID, identifier: identifier), word.text == choice.text else { return nil }
        return word
    }

    func word(for nativeID: Int, identifier: (NSAttributedString) -> Int) -> Candidate? {
        guard nativeID != NSNotFound else { return nil }
        let matches = labels.indices.filter { identifier(labels[$0]) == nativeID }
        guard matches.count == 1, let slot = matches.first else { return nil }
        return words[slot]
    }
}

/// One IMKServer owns the main system candidate window. An old client's
/// deactivation must never dismiss or select a new client's candidates.
@MainActor
final class SystemCandidatePanel {
    static let shared = SystemCandidatePanel()
    private var window: IMKCandidates?
    private weak var owner: InputSession?
    private var list: SystemCandidateList?
    private var highlighted: Candidate?
    private var updating = false
    private var fontSize: CGFloat = 0
    static let selectionKeys = [kVK_ANSI_1, kVK_ANSI_2, kVK_ANSI_3, kVK_ANSI_4, kVK_ANSI_5,
                                kVK_ANSI_6, kVK_ANSI_7, kVK_ANSI_8, kVK_ANSI_9, kVK_ANSI_0]

    private init() {}

    func isCurrent(for input: InputSession) -> Bool {
        owner === input && !updating && list?.matches(input) == true
    }

    // IMK can close its panel before sending the final selection. Visibility
    // gates key routing only. A callback still needs the matching snapshot.
    var isVisible: Bool { window?.isVisible() == true }

    func selection(for input: InputSession) -> Candidate? {
        guard isCurrent(for: input), isVisible, let list, let window else { return nil }
        if let choice = SystemCandidateList.Choice(window.selectedCandidateString()) {
            return list.resolve(choice, selectedID: window.selectedCandidate(),
                                identifier: { window.candidateStringIdentifier($0) })
        }
        return highlighted ?? list.words.first
    }

    // IMK registers the top-row virtual keys. For a keypad digit, ask it
    // which candidate is at that visible position, including after scrolling.
    func shortcut(_ digit: Int, for input: InputSession) -> Candidate? {
        guard isCurrent(for: input), isVisible, let list, let window,
              let line = Self.line(for: digit, type: window.panelType()) else { return nil }
        return list.word(for: window.candidateIdentifier(atLineNumber: line)) { window.candidateStringIdentifier($0) }
    }

    static func line(for digit: Int, type: IMKCandidatePanelType) -> Int? {
        // A grid line identifies a row, not an individual candidate.
        guard type != kIMKScrollingGridCandidatePanel, (0...9).contains(digit) else { return nil }
        return digit == 0 ? 9 : digit - 1
    }

    func hide(for input: InputSession) {
        guard owner === input else { return }
        owner = nil
        list = nil
        highlighted = nil
        window?.hide()
        window?.setCandidateData([])
    }

    func show(_ input: InputSession, server: IMKServer, type: IMKCandidatePanelType, size: CGFloat) -> Bool {
        if window == nil { window = IMKCandidates(server: server, panelType: type) }
        guard let window else { return false }
        if let prior = owner, prior !== input { hide(for: prior) }
        let code = input.rawInput
        let changed = window.panelType() != type
        let refresh = changed || fontSize != size || owner !== input || list?.matches(input) != true
        guard refresh || !window.isVisible() else { return true }
        updating = true
        defer { updating = false }
        if changed {
            window.hide()
            window.setPanelType(type)
        }
        if changed || fontSize != size {
            fontSize = size
            window.setSelectionKeys(Self.selectionKeys.map { NSNumber(value: $0) })
            window.setDismissesAutomatically(false)
            window.setAttributes([
                IMKCandidatesSendServerKeyEventFirst as String: NSNumber(value: true),
                NSAttributedString.Key.font.rawValue: NSFont.systemFont(ofSize: size)
            ])
        }
        let kept = list?.code == code && list?.page == input.page ? highlighted : nil
        let next = SystemCandidateList(words: input.candidates, code: code, page: input.page)
        owner = input
        list = next
        highlighted = kept.flatMap { next.words.contains($0) ? $0 : nil }
        window.setCandidateData(next.labels)
        window.show(IMKCandidatesLocationHint(kIMKLocateCandidatesBelowHint))
        if let highlighted, let slot = next.words.firstIndex(of: highlighted) {
            let id = window.candidateStringIdentifier(next.labels[slot])
            if id == NSNotFound || !window.selectCandidate(withIdentifier: id) { self.highlighted = nil }
        }
        return true
    }

    func receive(_ choice: SystemCandidateList.Choice?, for input: InputSession, confirmed: Bool,
                 onFailure: () -> Void) {
        guard isCurrent(for: input), let list, let window else { return }
        guard let choice,
              let word = list.resolve(choice, selectedID: window.selectedCandidate(),
                                      identifier: { window.candidateStringIdentifier($0) }),
              input.containsCandidate(word) else {
            // Never replay an ambiguous selection against a different word.
            if confirmed, !window.isVisible() || choice?.token == nil { onFailure() }
            return
        }
        if confirmed {
            hide(for: input)
            input.select(word.index)
        } else {
            highlighted = word
        }
    }
}
