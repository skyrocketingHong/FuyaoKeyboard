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
    private var fade: CandidateFade?
    private var trackingClick = false
    var acceptsInput: Bool { isVisible && session != nil }
    private var reduceMotion: Bool { NSWorkspace.shared.accessibilityDisplayShouldReduceMotion }
    private var displayClock: CADisplayLink?
    private var needsRefresh = false
    var changeFilter: ((CandidateFilter) -> Void)?
    var explicitSelection: Bool { browsing || components }
    var selection: Candidate? { focused?.word }
    // Component lookup has its own Rime session and no corresponding input-menu filter.
    var activeFilter: CandidateFilter? { components ? nil : gridTab?.filter ?? currentFilter }
    var filtered: Bool { activeFilter != .all }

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

    func hide(immediately: Bool = false) {
        guard session != nil || immediately else { return }
        stopTransition()
        // The last frame can fade, but must not keep intercepting keys or clicks.
        session = nil
        ignoresMouseEvents = true
        focused = nil
        lastCode = ""
        browsing = false
        expanded = false
        gridTab = nil
        limit = 0
        presentation &+= 1
        buttons.removeAll(keepingCapacity: true)
        candidates.more = nil
        if immediately || !isVisible { finishHiding() }
        else { setVisibleOpacity(false) }
    }

    private func finishHiding() {
        fade = nil
        if isVisible { orderOut(nil) }
        candidates.clear()
        alphaValue = 0
        updateClock()
    }

    func show(_ input: InputSession, at rect: NSRect, screen: NSScreen, filter: CandidateFilter) {
        let code = input.conversionText ?? input.rawInput
        let changed = session !== input || code != lastCode || input.page != lastPage || input.conversionText != nil
        if !changed, let transition, transition.kind != .resize, currentFilter == filter,
           savedRect == rect, screenBounds == screen.visibleFrame {
            needsRefresh = true
            return
        }
        let opening = session == nil
        if opening && fade != nil { candidates.clear() }
        if changed {
            if session !== input || code.isEmpty || lastCode.isEmpty || input.conversionText != nil {
                expanded = false
            }
            gridTab = nil
            limit = 0
            browsing = false
        }
        let sameLine = savedRect == rect && screenBounds == screen.visibleFrame
        savedRect = rect
        screenBounds = screen.visibleFrame
        currentFilter = filter
        lastPage = input.page
        lastCode = code
        session = input
        displayPage(opening: opening, resize: sameLine || opening, refit: changed)
    }

    func reposition(at rect: NSRect, screen: NSScreen) {
        guard acceptsInput, rect != savedRect || screenBounds != screen.visibleFrame else { return }
        savedRect = rect
        screenBounds = screen.visibleFrame
        if trackingClick { needsRefresh = true; return }
        let size = transition?.kind == .collapse ? compactSize : measuredSize()
        let next = panelFrame(for: size)
        guard !next.isEmpty else { hide(immediately: true); return }
        if let transition {
            if next != transition.target { displayPage(preservingOffset: true) }
        } else if next != frame { setFrame(next, display: true) }
    }

    private func measuredSize(refit: Bool = false) -> NSSize {
        let limit = CandidateLayout.widthLimit(base: style.windowWidth, at: savedRect, in: screenBounds)
        // New keystrokes may extend either layout. Opening the grid, switching
        // tabs and loading another batch keep the width of the current input.
        let size = candidates.fittedSize(maxWidth: limit, matching: expanded && !refit ? compactSize.width : nil)
        if expanded {
            compactSize.width = size.width
            if let height = candidates.compactHeight { compactSize.height = height }
        } else { compactSize = size }
        return size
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
        expanded = value
        if value && transition?.kind != .collapse {
            gridTab = nil
            limit = 0
            displayPage(animateExpansion: true)
        } else {
            // Keep the grid laid out until its last visible row folds away.
            // Reversing a fold reuses the live grid, scroll position and selection.
            let gridSize = candidates.revealSize ?? transition?.target.size ?? frame.size
            if transition?.kind == .resize { stopTransition() }
            let target = panelFrame(for: value ? gridSize : compactSize)
            if !animate(to: target, kind: value ? .expand : .collapse, gridSize: gridSize) { displayPage() }
        }
        return true
    }

    private func updateClock() {
        if transition == nil && fade == nil {
            displayClock?.invalidate()
            displayClock = nil
        } else if displayClock == nil {
            let clock = displayLink(target: self, selector: #selector(advance(_:)))
            displayClock = clock
            clock.add(to: .main, forMode: .common)
        }
    }

    private func setVisibleOpacity(_ showing: Bool) {
        let full = min(showing ? 0.10 : 0.08, style.transitionDuration(expanding: showing))
        let duration = CandidateTransition.remainingDuration(full, from: alphaValue, to: showing ? 1 : 0,
                                                              fullDistance: 1)
        if reduceMotion || duration == 0 {
            fade = nil
            if showing { alphaValue = 1; updateClock() }
            else { finishHiding() }
            return
        }
        fade = CandidateFade(start: alphaValue, showing: showing, begin: CACurrentMediaTime(), duration: duration)
        updateClock()
    }

    private func animate(to target: NSRect, kind: CandidateTransition.Kind, gridSize: NSSize? = nil) -> Bool {
        var duration = style.transitionDuration(expanding: kind != .collapse)
        if kind != .resize, let gridSize, candidates.revealSize != nil {
            duration = CandidateTransition.remainingDuration(duration, from: frame.height, to: target.height,
                                                             fullDistance: gridSize.height - compactSize.height)
        }
        guard isVisible, !target.isEmpty, frame != target, duration > 0, !reduceMotion else { return false }
        if kind == .resize { candidates.revealingWidth = true }
        else { candidates.revealSize = gridSize ?? target.size }
        candidates.layoutSubtreeIfNeeded()
        let motion = CandidateTransition(from: frame, to: target, caret: savedRect,
                                         begin: CACurrentMediaTime(), duration: duration, kind: kind,
                                         scale: backingScaleFactor)
        transition = motion
        if frame != motion.start { setFrame(motion.start, display: false) }
        updateClock()
        return true
    }

    @objc private func advance(_ clock: CADisplayLink) {
        guard clock === displayClock, !trackingClick else { return }
        let now = clock.targetTimestamp
        let immediate = reduceMotion
        if let fade {
            alphaValue = immediate ? fade.target : fade.opacity(at: now)
            if alphaValue == fade.target {
                self.fade = nil
                if !fade.showing { finishHiding(); return }
                updateClock()
            }
        }
        guard let motion = transition else { return }
        let next = immediate ? motion.target : motion.frame(at: now)
        if next != frame {
            setFrame(next, display: false)
            candidates.layoutSubtreeIfNeeded()
        }
        if next == motion.target {
            let refresh = needsRefresh || motion.kind == .collapse
            stopTransition()
            if refresh { displayPage() }
            else { candidates.reveal(focused) }
        }
    }

    private func stopTransition() {
        transition = nil
        needsRefresh = false
        candidates.revealingWidth = false
        candidates.revealSize = nil
        updateClock()
    }

    func selectFilter(_ filter: CandidateFilter) {
        gridTab = nil
        browsing = false
        changeFilter?(filter)
    }

    private func displayPage(animateExpansion: Bool = false, preservingOffset: Bool = false,
                             opening: Bool = false, resize: Bool = false, refit: Bool = false) {
        guard let input = session else { return }
        if !expanded { gridTab = nil; limit = 0 }
        if transition?.kind != .resize { stopTransition() }
        presentation &+= 1
        let revision = presentation
        let previous = browsing ? selection : nil
        let offset = candidates.offset
        style = CandidateStyle.load(KeyboardStorage.defaults.data(forKey: CandidateStyle.key) ?? Data())
        if hasShadow != style.shadow { hasShadow = style.shadow }
        let draft = input.conversionText
        let preedit = draft.map { $0.isEmpty ? keyboardString("输入文字、数字或算式") : $0 }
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
        let groups = filter.groups(words)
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
        let size = measuredSize(refit: refit)
        let target = panelFrame(for: size)
        guard !target.isEmpty else { hide(immediately: true); return }
        if opening {
            ignoresMouseEvents = false
            // A keystroke can reverse the previous fade before orderOut.
            // Keep its actual frame when the insertion point has not moved.
            if !isVisible || frame.minX != target.minX || (frame.maxY != target.maxY && frame.minY != target.minY) {
                let base = NSSize(width: min(style.windowWidth, size.width), height: size.height)
                setFrame(panelFrame(for: base), display: false)
            }
            if !isVisible {
                alphaValue = reduceMotion || !style.animations ? 1 : 0.04
                orderFrontRegardless()
            }
            setVisibleOpacity(true)
        }
        // Keep a running resize on a same-width rerank. A new target always
        // starts at the actual interpolated frame, never the old end point.
        if transition?.target != target || animateExpansion {
            stopTransition()
            let shouldAnimate = animateExpansion || (resize && frame.size != target.size)
            if target != frame && (!shouldAnimate || !animate(to: target, kind: animateExpansion ? .expand : .resize)) {
                setFrame(target, display: false)
            }
        }
        candidates.layoutSubtreeIfNeeded()
        if preservingOffset { candidates.restoreOffset(offset) }
        else if let focused, transition?.kind != .resize { candidates.reveal(focused) }
        else { candidates.restoreOffset(.zero) }
    }

    func cycleFilter(backward: Bool) -> Bool {
        expanded && candidates.cycleTab(backward: backward)
    }

    func moveRow(backward: Bool) {
        guard expanded, let current = focused else { return }
        if let next = candidates.adjacentRow(to: current, backward: backward) {
            focus(next)
        } else if !backward, let more = candidates.more {
            candidates.more = nil
            more()
            if let focused, let next = candidates.adjacentRow(to: focused, backward: false) { focus(next) }
        }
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
            trackingClick = true
            input?.setTracking(true)
            defer {
                trackingClick = false
                input?.setTracking(false)
                if needsRefresh && session === input { displayPage() }
            }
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
