import AppKit
import KeyboardCore

@MainActor
final class CandidatePanel: NSPanel {
    private let candidates = CandidateView()
    private weak var session: InputSession?
    private var buttons: [CandidateButton] = []
    private var focused: CandidateButton?
    private var lastCode = ""
    private var lastPage = 0
    private(set) var browsing = false
    var clearFilter: (() -> Void)?
    var selection: Candidate? { focused?.word }
    override var canBecomeKey: Bool { false }
    override var canBecomeMain: Bool { false }

    init() {
        super.init(contentRect: .zero, styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: true)
        isReleasedWhenClosed = false
        level = .popUpMenu
        collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .transient, .ignoresCycle]
        hasShadow = true
        isOpaque = false
        backgroundColor = .clear
        hidesOnDeactivate = false
        becomesKeyOnlyIfNeeded = true

        animationBehavior = .none
        contentView = candidates
    }

    func hide() {
        candidates.endTransition()
        orderOut(nil)
        session = nil
        focused = nil
        lastCode = ""
        browsing = false
        removeItems()
    }

    private func removeItems() {
        buttons.removeAll(keepingCapacity: true)
        candidates.clear()
    }

    func show(_ input: InputSession, at rect: NSRect, screen: NSScreen, filter: CandidateFilter) {
        let defaults = KeyboardStorage.defaults
        let vertical = defaults.bool(forKey: "verticalCandidates")
        let showComment = !defaults.bool(forKey: "hideComments")
        let code = input.conversionText ?? input.rawInput
        let previous = session === input && code == lastCode && browsing ? selection : nil
        let reveal = !isVisible || lastPage != input.page
        lastPage = input.page
        session = input
        lastCode = code
        removeItems()
        let preedit: String
        if let draft = input.conversionText {
            preedit = draft.isEmpty ? keyboardString("输入文字、数字或算式") : String(draft.suffix(60))
        } else { preedit = defaults.bool(forKey: "hidePreedit") ? "" : input.preedit }
        candidates.configure(vertical: vertical, preedit: preedit)
        configurePager(input)
        let groups = filter == .all ? [CandidateGroup(words: input.candidates)]
            : HanIndex.bundled?.filter(input.candidates, mode: filter) ?? [CandidateGroup(words: input.candidates)]
        for group in groups {
            if let heading = group.heading {
                let label = NSTextField(labelWithString: heading)
                label.font = .systemFont(ofSize: 12, weight: .semibold)
                label.textColor = .secondaryLabelColor
                candidates.stack.addArrangedSubview(label)
            }
            for word in group.words {
                let button = CandidateButton(word: word, number: input.number(for: word.index), showComment: showComment)
                button.target = self
                button.action = #selector(confirmCandidate)
                if input.canForget && !word.isConversion {
                    let menu = NSMenu()
                    let forget = menu.addItem(withTitle: keyboardString("忘记此词"),
                                              action: #selector(removeWord), keyEquivalent: "")
                    forget.target = self
                    forget.representedObject = word
                    button.menu = menu
                }
                buttons.append(button)
                candidates.stack.addArrangedSubview(button)
            }
        }
        if buttons.isEmpty, input.conversionText != nil {
            candidates.stack.addArrangedSubview(NSTextField(labelWithString: keyboardString("暂无转换结果")))
        } else if buttons.isEmpty {
            let reset = NSButton(title: keyboardString("显示全部候选"), target: self, action: #selector(resetFilter))
            reset.bezelStyle = .accessoryBarAction
            candidates.stack.addArrangedSubview(reset)
        }
        let kept = buttons.first { $0.word == previous }
        browsing = kept != nil
        let highlighted = input.highlight == 0 ? nil : buttons.first { input.number(for: $0.word.index) == input.highlight + 1 }
        focused = kept ?? highlighted ?? buttons.first
        focused?.current = true
        let frame = CandidateLayout.frame(fitting: candidates.contentSize, at: rect, in: screen.visibleFrame)
        guard !frame.isEmpty else { hide(); return }
        setFrame(frame, display: false)
        candidates.layoutSubtreeIfNeeded()
        candidates.reveal(focused)
        candidates.transition(animated: reveal)
        orderFrontRegardless()
    }

    private func configurePager(_ input: InputSession) {
        if input.conversionText != nil {
            for (title, symbol, action) in [(keyboardString("清空转换内容"), "delete.left", #selector(clearDraft)),
                                             (keyboardString("取消"), "xmark", #selector(cancelConversion))] {
                let image = NSImage(systemSymbolName: symbol, accessibilityDescription: title) ?? NSImage()
                let button = NSButton(image: image, target: self, action: action)
                button.bezelStyle = .accessoryBarAction
                button.toolTip = title
                candidates.controls.addArrangedSubview(button)
            }
            candidates.header.addArrangedSubview(candidates.pager)
            return
        }
        guard input.page > 0 || !input.isLastPage else { return }
        for backward in [true, false] {
            let title = backward ? keyboardString("上一页") : keyboardString("下一页")
            let symbol = backward ? "chevron.left" : "chevron.right"
            let image = NSImage(systemSymbolName: symbol, accessibilityDescription: title) ?? NSImage()
            let button = NSButton(image: image, target: self, action: #selector(turnPage))
            button.bezelStyle = .accessoryBarAction
            button.tag = backward ? -1 : 1
            button.isEnabled = backward ? input.page > 0 : !input.isLastPage
            button.toolTip = title
            button.setAccessibilityLabel(title)
            candidates.controls.addArrangedSubview(button)
            if backward {
                let page = NSTextField(labelWithString: (input.page + 1).formatted())
                page.font = .monospacedDigitSystemFont(ofSize: 12, weight: .regular)
                page.setAccessibilityLabel(keyboardString("第 \(input.page + 1) 页"))
                candidates.controls.addArrangedSubview(page)
            }
        }
        candidates.header.addArrangedSubview(candidates.pager)
    }

    func move(by amount: Int) -> Bool {
        guard let focused, let index = buttons.firstIndex(of: focused), let session else { return false }
        let next = index + amount
        if !buttons.indices.contains(next) {
            let backward = amount < 0
            if backward ? session.page > 0 : !session.isLastPage {
                session.changePage(backward: backward)
                if backward, let last = buttons.last { focus(last) }
            }
        } else { focus(buttons[next]) }
        return true
    }

    private func focus(_ button: CandidateButton) {
        browsing = true
        focused?.current = false
        focused = button
        button.current = true
        candidates.reveal(button)
    }

    override func sendEvent(_ event: NSEvent) {
        if event.type == .leftMouseDown || event.type == .rightMouseDown {
            let input = session
            input?.setTracking(true)
            defer { input?.setTracking(false) }
            super.sendEvent(event)
        } else { super.sendEvent(event) }
    }

    @objc private func confirmCandidate(_ sender: CandidateButton) {
        guard buttons.contains(sender) else { return }
        session?.select(sender.word.index)
    }

    @objc private func clearDraft() { session?.editConversion("") }
    @objc private func cancelConversion() { session?.endConversion() }
    @objc private func turnPage(_ sender: NSButton) { session?.changePage(backward: sender.tag < 0) }
    @objc private func resetFilter() { clearFilter?() }
    @objc private func removeWord(_ sender: NSMenuItem) {
        guard let word = sender.representedObject as? Candidate, session?.candidates.contains(word) == true else { return }
        session?.forget(word.index)
    }
}
