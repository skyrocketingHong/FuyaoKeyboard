import AppKit
import KeyboardCore

@MainActor
final class CandidatePanel: NSPanel {
    private let backdrop = CandidateBackdrop()
    private let header = NSStackView()
    private let stack = NSStackView()
    private let scroll = NSScrollView()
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
        contentView = backdrop
        backdrop.addSubview(header)
        backdrop.addSubview(scroll)
        header.orientation = .horizontal
        header.alignment = .centerY
        header.edgeInsets = NSEdgeInsets(top: 6, left: 12, bottom: 0, right: 8)
        header.spacing = 6
        stack.spacing = 4
        scroll.drawsBackground = false
        scroll.documentView = stack
        scroll.autohidesScrollers = true
        scroll.scrollerStyle = .overlay
    }

    func hide() {
        stack.layer?.removeAllAnimations()
        stack.alphaValue = 1
        orderOut(nil)
        session = nil
        focused = nil
        lastCode = ""
        browsing = false
        removeItems()
    }

    private func removeItems() {
        buttons.removeAll(keepingCapacity: true)
        for container in [backdrop.controls, header, stack] {
            for view in container.arrangedSubviews {
                container.removeArrangedSubview(view)
                view.removeFromSuperview()
            }
        }
    }

    func show(_ input: InputSession, at rect: NSRect, screen: NSScreen, filter: CandidateFilter) {
        let defaults = KeyboardStorage.defaults
        let vertical = defaults.bool(forKey: "verticalCandidates")
        let showComment = !defaults.bool(forKey: "hideComments")
        let code = input.rawInput
        let previous = session === input && code == lastCode && browsing ? selection : nil
        let reveal = !isVisible || lastPage != input.page
        lastPage = input.page
        session = input
        lastCode = code
        removeItems()
        let margin: CGFloat = vertical ? 9 : 6
        stack.edgeInsets = NSEdgeInsets(top: 6, left: margin, bottom: 6, right: margin)
        stack.orientation = vertical ? .vertical : .horizontal
        stack.alignment = vertical ? .leading : .centerY
        configureHeader(input, showCode: !defaults.bool(forKey: "hidePreedit"))
        let groups = filter == .all ? [CandidateGroup(words: input.candidates)]
            : HanIndex.bundled?.filter(input.candidates, mode: filter) ?? [CandidateGroup(words: input.candidates)]
        for group in groups {
            if let heading = group.heading {
                let label = NSTextField(labelWithString: heading)
                label.font = .systemFont(ofSize: 12, weight: .semibold)
                label.textColor = .secondaryLabelColor
                stack.addArrangedSubview(label)
            }
            for word in group.words {
                let button = CandidateButton(word: word, number: input.number(for: word.index), showComment: showComment)
                button.target = self
                button.action = #selector(confirmCandidate)
                if input.canForget {
                    let menu = NSMenu()
                    let forget = menu.addItem(withTitle: String(localized: "忘记此词"),
                                              action: #selector(removeWord), keyEquivalent: "")
                    forget.target = self
                    forget.representedObject = word
                    button.menu = menu
                }
                buttons.append(button)
                stack.addArrangedSubview(button)
            }
        }
        if buttons.isEmpty {
            let reset = NSButton(title: String(localized: "显示全部候选"), target: self, action: #selector(resetFilter))
            reset.bezelStyle = .accessoryBarAction
            stack.addArrangedSubview(reset)
        }
        let kept = buttons.first { $0.word == previous }
        browsing = kept != nil
        let highlighted = input.highlight == 0 ? nil : buttons.first { input.number(for: $0.word.index) == input.highlight + 1 }
        focused = kept ?? highlighted ?? buttons.first
        focused?.current = true
        layoutContent(at: rect, in: screen.visibleFrame)
        revealFocus()
        // Keep rapid typing, repositioning and prediction updates immediate.
        if reveal && !NSWorkspace.shared.accessibilityDisplayShouldReduceMotion {
            stack.alphaValue = 0.65
            NSAnimationContext.runAnimationGroup { context in
                context.duration = 0.12
                context.timingFunction = CAMediaTimingFunction(name: .easeOut)
                stack.animator().alphaValue = 1
            }
        } else {
            stack.layer?.removeAllAnimations()
            stack.alphaValue = 1
        }
        orderFrontRegardless()
    }

    private func configureHeader(_ input: InputSession, showCode: Bool) {
        if showCode && !input.preedit.isEmpty {
            let field = NSTextField(labelWithString: String(input.preedit.prefix(60)))
            field.lineBreakMode = .byTruncatingMiddle
            field.font = .systemFont(ofSize: 13, weight: .medium)
            field.textColor = .secondaryLabelColor
            field.setContentHuggingPriority(.defaultLow, for: .horizontal)
            field.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
            header.addArrangedSubview(field)
        }
        guard input.page > 0 || !input.isLastPage else { return }
        for backward in [true, false] {
            let title = backward ? String(localized: "上一页") : String(localized: "下一页")
            let symbol = backward ? "chevron.left" : "chevron.right"
            let image = NSImage(systemSymbolName: symbol, accessibilityDescription: title) ?? NSImage()
            let button = NSButton(image: image, target: self, action: #selector(turnPage))
            button.bezelStyle = .accessoryBarAction
            button.tag = backward ? -1 : 1
            button.isEnabled = backward ? input.page > 0 : !input.isLastPage
            button.toolTip = title
            button.setAccessibilityLabel(title)
            backdrop.controls.addArrangedSubview(button)
            if backward {
                let page = NSTextField(labelWithString: (input.page + 1).formatted())
                page.font = .monospacedDigitSystemFont(ofSize: 12, weight: .regular)
                page.setAccessibilityLabel(String(localized: "第 \(input.page + 1) 页"))
                backdrop.controls.addArrangedSubview(page)
            }
        }
        header.addArrangedSubview(backdrop.pager)
    }

    private func layoutContent(at caret: CGRect, in screen: CGRect) {
        let top = header.arrangedSubviews.isEmpty ? .zero : header.fittingSize
        let list = stack.fittingSize
        let size = NSSize(width: max(top.width, list.width), height: top.height + list.height)
        let frame = CandidateLayout.frame(fitting: size, at: caret, in: screen)
        setFrame(frame, display: false)
        let height = max(0, frame.height - top.height)
        header.frame = NSRect(x: 0, y: height, width: frame.width, height: top.height)
        header.isHidden = top.height == 0
        scroll.frame = NSRect(x: 0, y: 0, width: frame.width, height: height)
        scroll.hasHorizontalScroller = list.width > frame.width
        scroll.hasVerticalScroller = list.height > height
        stack.setFrameSize(list)
        stack.layoutSubtreeIfNeeded()
        stack.scroll(NSPoint(x: 0, y: stack.isFlipped ? 0 : max(0, list.height - height)))
    }

    private func revealFocus() {
        guard let focused else { return }
        stack.scrollToVisible(focused.frame.insetBy(dx: -4, dy: -4))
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
        revealFocus()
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

    @objc private func turnPage(_ sender: NSButton) { session?.changePage(backward: sender.tag < 0) }
    @objc private func resetFilter() { clearFilter?() }
    @objc private func removeWord(_ sender: NSMenuItem) {
        guard let word = sender.representedObject as? Candidate, session?.candidates.contains(word) == true else { return }
        session?.forget(word.index)
    }
}
