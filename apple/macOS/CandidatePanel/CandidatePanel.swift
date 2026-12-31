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
    private var browsing = false
    private(set) var expanded = false
    private var gridTab: CandidateTab?
    private var components: Bool { gridTab == .components }
    private var limit = 0
    private var currentFilter = CandidateFilter.all
    private var savedRect = NSRect.zero
    private var screenBounds = NSRect.zero
    private var presentation = 0
    private var style = CandidateStyle()
    private var compactSize = NSSize.zero
    private var transition: CandidateTransition?
    private var displayClock: CADisplayLink?
    private var needsRefresh = false
    var changeFilter: ((CandidateFilter) -> Void)?
    var explicitSelection: Bool { browsing || components }
    var selection: Candidate? { focused?.word }
    var filtered: Bool { components || (gridTab?.filter ?? currentFilter) != .all }

    func shortcut(_ digit: Int) -> Candidate? {
        candidates.shortcut(digit)
    }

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
        candidates.toggleExpanded = { [weak self] in
            guard let self else { return }
            _ = setExpanded(!expanded)
        }
        candidates.changeTab = { [weak self] tab in
            guard let self else { return }
            gridTab = tab
            browsing = false
            limit = 0
            displayPage()
        }
        candidates.pageAction = { [weak self] direction in
            guard let input = self?.session else { return }
            if input.conversionText == nil { input.changePage(backward: direction < 0) }
            else if direction < 0 { input.editConversion("") }
            else { input.endConversion() }
        }
    }

    func hide() {
        stopTransition()
        if isVisible { orderOut(nil) }
        session = nil
        focused = nil
        lastCode = ""
        browsing = false
        expanded = false
        gridTab = nil
        limit = 0
        presentation &+= 1
        buttons.removeAll(keepingCapacity: true)
        candidates.clear()
    }

    func show(_ input: InputSession, at rect: NSRect, screen: NSScreen, filter: CandidateFilter) {
        let code = input.conversionText ?? input.rawInput
        let changed = session !== input || code != lastCode || input.page != lastPage || input.conversionText != nil
        if !changed, transition != nil, currentFilter == filter, savedRect == rect,
           screenBounds == screen.visibleFrame {
            // A late ranking update must not restart the animation or move a pressed target.
            needsRefresh = true
            return
        }
        if changed {
            gridTab = nil
            expanded = false
            limit = 0
            browsing = false
        }
        savedRect = rect
        screenBounds = screen.visibleFrame
        currentFilter = filter
        lastPage = input.page
        lastCode = code
        session = input
        displayPage()
    }

    func reposition(at rect: NSRect, screen: NSScreen) {
        guard rect != savedRect || screenBounds != screen.visibleFrame else { return }
        savedRect = rect
        screenBounds = screen.visibleFrame
        if let transition {
            let size = expanded ? candidates.contentSize : compactSize
            if panelFrame(for: size) != transition.target { displayPage() }
            return
        }
        let next = panelFrame(for: candidates.contentSize)
        guard !next.isEmpty else { hide(); return }
        if next != frame { setFrame(next, display: true) }
    }

    private func panelFrame(for size: NSSize) -> NSRect {
        // Keep an open panel above the text if it moved there to fit the grid.
        // Re-evaluate the preferred side for the next composition.
        let gap = style[.lineGap]
        let above = isVisible && frame.minY == ceil(savedRect.maxY + gap)
        return CandidateLayout.frame(fitting: size, at: savedRect, in: screenBounds, gap: gap, preferAbove: above)
    }

    func setExpanded(_ value: Bool) -> Bool {
        guard value != expanded, let session, !session.showingSuggestions, session.conversionText == nil else { return false }
        if value && transition == nil { compactSize = candidates.contentSize }
        expanded = value
        gridTab = nil
        limit = 0
        if value {
            displayPage(animateExpansion: true)
        } else {
            // Keep the grid laid out until its last visible row folds away.
            let gridSize = candidates.revealSize ?? frame.size
            stopTransition()
            if !animate(to: panelFrame(for: compactSize), gridSize: gridSize) { displayPage() }
        }
        return true
    }

    private func animate(to target: NSRect, gridSize: NSSize? = nil) -> Bool {
        let duration = style.transitionDuration(expanding: expanded)
        guard isVisible, !target.isEmpty, frame != target, duration > 0,
              !NSWorkspace.shared.accessibilityDisplayShouldReduceMotion else { return false }
        candidates.revealSize = gridSize ?? target.size
        candidates.layoutSubtreeIfNeeded()
        let motion = CandidateTransition(from: frame, to: target, caret: savedRect,
                                         begin: CACurrentMediaTime(), duration: duration)
        transition = motion
        if frame != motion.start { setFrame(motion.start, display: false) }
        let clock = displayLink(target: self, selector: #selector(advance(_:)))
        displayClock = clock
        clock.add(to: .main, forMode: .common)
        return true
    }

    @objc private func advance(_ clock: CADisplayLink) {
        guard clock === displayClock, let motion = transition else { return }
        let next = NSWorkspace.shared.accessibilityDisplayShouldReduceMotion
            ? motion.target : motion.frame(at: clock.targetTimestamp)
        if next != frame {
            setFrame(next, display: false)
            candidates.layoutSubtreeIfNeeded()
        }
        if next == motion.target {
            let refresh = needsRefresh || !expanded
            stopTransition()
            if refresh { displayPage() }
            else { candidates.reveal(focused) }
        }
    }

    private func stopTransition() {
        displayClock?.invalidate()
        displayClock = nil
        transition = nil
        needsRefresh = false
        candidates.revealSize = nil
    }

    func selectFilter(_ filter: CandidateFilter) {
        gridTab = nil
        browsing = false
        changeFilter?(filter)
    }

    private func displayPage(animateExpansion: Bool = false, preservingOffset: Bool = false) {
        guard let input = session else { return }
        stopTransition()
        presentation &+= 1
        let revision = presentation
        let previous = browsing ? selection : nil
        let offset = candidates.offset
        style = CandidateStyle.load(KeyboardStorage.defaults.data(forKey: CandidateStyle.key) ?? Data())
        if hasShadow != style.shadow { hasShadow = style.shadow }
        let draft = input.conversionText
        let preedit = draft.map { $0.isEmpty ? keyboardString("输入文字、数字或算式") : String($0.suffix(60)) }
            ?? (style.showCode ? input.preedit : "")
        let filter = input.showingSuggestions ? .all : gridTab?.filter ?? currentFilter
        let tab = gridTab ?? CandidateTab.allCases.first { $0.filter == filter }
        candidates.configure(style: style, expanded: expanded, canExpand: draft == nil && !input.showingSuggestions, tab: tab,
                             preedit: preedit, page: input.page, last: input.isLastPage, conversion: draft != nil)
        buttons.removeAll(keepingCapacity: true)
        let words: [Candidate]
        if input.showingSuggestions {
            words = Array(input.candidates.prefix(1))
        } else if components {
            words = input.componentCandidates()
        } else if expanded {
            let batch = max(64, Int(style[.rows] * style[.columns]) * 2)
            // Rare filters need a wider search than a single viewport.
            if limit == 0 { limit = filter == .all ? batch : 512 }
            words = input.expandedCandidates(limit: limit)
            if words.count == limit && limit < 512 {
                candidates.more = { [weak self] in
                    guard let self, self.presentation == revision else { return }
                    limit = min(512, limit + batch)
                    displayPage(preservingOffset: true)
                }
            }
        } else if draft == nil && style.mode == .compact && filter == .all && input.candidates.count < Int(style[.columns]) {
            words = input.expandedCandidates(limit: Int(style[.columns]))
        } else {
            words = input.candidates
        }
        let groups = filter == .all ? [CandidateGroup(words: words)]
            : HanIndex.bundled?.filter(words, mode: filter) ?? [CandidateGroup(words: words)]
        let numbered = draft == nil && !input.showingSuggestions && input.schemaID != "t9"
        for group in groups {
            if let heading = group.heading { candidates.addHeading(heading) }
            for word in group.words {
                let button = candidates.addWord(word, numbered: numbered)
                button.target = self
                button.action = #selector(confirmCandidate)
                if input.canForget && !input.showingSuggestions && !word.isConversion && button.menu == nil {
                    let menu = NSMenu()
                    let forget = menu.addItem(withTitle: keyboardString("忘记此词"),
                                              action: #selector(removeWord), keyEquivalent: "")
                    forget.target = self
                    forget.representedObject = word
                    button.menu = menu
                } else if !input.canForget || input.showingSuggestions { button.menu = nil }
                buttons.append(button)
            }
        }
        if buttons.isEmpty, input.conversionText != nil {
            candidates.add(NSTextField(labelWithString: keyboardString("暂无转换结果")))
        } else if buttons.isEmpty {
            let reset = NSButton(title: keyboardString("显示全部候选"), target: self, action: #selector(resetFilter))
            reset.bezelStyle = .accessoryBarAction
            candidates.add(reset)
        }
        candidates.finishUpdates()
        let kept = buttons.first { $0.word == previous }
        browsing = kept != nil
        let highlighted = input.highlight == 0 ? nil : buttons.first { input.number(for: $0.word.index) == input.highlight + 1 }
        let next = kept ?? highlighted ?? buttons.first
        if next !== focused { focused?.current = false }
        focused = next
        focused?.current = true
        let target = panelFrame(for: candidates.contentSize)
        guard !target.isEmpty else { hide(); return }
        let animating = animateExpansion && animate(to: target)
        if !animating, target != frame { setFrame(target, display: false) }
        candidates.layoutSubtreeIfNeeded()
        if preservingOffset { candidates.restoreOffset(offset) }
        else if let focused { candidates.reveal(focused) }
        else { candidates.restoreOffset(.zero) }
        if !isVisible { orderFrontRegardless() }
    }

    func move(by amount: Int) -> Bool {
        guard let focused, let index = buttons.firstIndex(of: focused), let session else { return false }
        let next = index + amount
        if next >= buttons.count, let more = candidates.more {
            candidates.more = nil
            more()
            if buttons.indices.contains(next) { focus(buttons[next]); return true }
        }
        if !buttons.indices.contains(next) {
            let backward = amount < 0
            if !expanded && (backward ? session.page > 0 : !session.isLastPage) {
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
        if let session, session.showingSuggestions,
           [.leftMouseDown, .rightMouseDown, .otherMouseDown, .scrollWheel].contains(event.type) {
            session.dismissSuggestions()
            return
        }
        if event.type == .leftMouseDown || event.type == .rightMouseDown {
            let input = session
            input?.setTracking(true)
            defer { input?.setTracking(false) }
            super.sendEvent(event)
        } else { super.sendEvent(event) }
    }

    @objc private func confirmCandidate(_ sender: CandidateButton) {
        guard buttons.contains(sender), session?.containsCandidate(sender.word) == true else { return }
        session?.select(sender.word.index)
    }

    @objc private func resetFilter() { selectFilter(.all) }
    @objc private func removeWord(_ sender: NSMenuItem) {
        guard let word = sender.representedObject as? Candidate, session?.containsCandidate(word) == true else { return }
        session?.forget(word.index)
    }
}
