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
    private var lineGap: CGFloat = 4
    var changeFilter: ((CandidateFilter) -> Void)?
    var explicitSelection: Bool { browsing || components }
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
        candidates.toggleExpanded = { [weak self] in
            guard let self else { return }
            _ = setExpanded(!expanded)
        }
        candidates.changeTab = { [weak self] tab in
            guard let self else { return }
            gridTab = tab
            browsing = false
            limit = 0
            displayPage(animated: true)
        }
        candidates.pageAction = { [weak self] direction in
            guard let input = self?.session else { return }
            if input.conversionText == nil { input.changePage(backward: direction < 0) }
            else if direction < 0 { input.editConversion("") }
            else { input.endConversion() }
        }
    }

    func hide() {
        candidates.endTransition()
        orderOut(nil)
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
        if session !== input || code != lastCode || input.page != lastPage || input.conversionText != nil {
            gridTab = nil
            expanded = false
            limit = 0
            browsing = false
        }
        savedRect = rect
        screenBounds = screen.visibleFrame
        currentFilter = filter
        let reveal = !isVisible || lastPage != input.page
        lastPage = input.page
        lastCode = code
        session = input
        displayPage(animated: reveal)
    }

    func reposition(at rect: NSRect, screen: NSScreen) {
        savedRect = rect
        screenBounds = screen.visibleFrame
        let next = CandidateLayout.frame(fitting: candidates.contentSize, at: rect, in: screenBounds, gap: lineGap)
        guard !next.isEmpty else { hide(); return }
        if next != frame { setFrame(next, display: true) }
    }

    func setExpanded(_ value: Bool) -> Bool {
        guard value != expanded, let session, session.conversionText == nil else { return false }
        expanded = value
        gridTab = nil
        limit = 0
        displayPage(animated: true)
        return true
    }

    func selectFilter(_ filter: CandidateFilter) {
        gridTab = nil
        browsing = false
        changeFilter?(filter)
    }

    private func displayPage(animated: Bool, preservingOffset: Bool = false) {
        guard let input = session else { return }
        presentation &+= 1
        let revision = presentation
        let previous = browsing ? selection : nil
        let offset = candidates.offset
        let style = CandidateStyle.load(KeyboardStorage.defaults.data(forKey: CandidateStyle.key) ?? Data())
        lineGap = style[.lineGap]
        hasShadow = style.shadow
        let draft = input.conversionText
        let preedit = draft.map { $0.isEmpty ? keyboardString("输入文字、数字或算式") : String($0.suffix(60)) }
            ?? (style.showCode ? input.preedit : "")
        let filter = gridTab?.filter ?? currentFilter
        let tab = gridTab ?? CandidateTab.allCases.first { $0.filter == filter }
        candidates.configure(style: style, expanded: expanded, canExpand: draft == nil, tab: tab,
                             preedit: preedit, page: input.page, last: input.isLastPage, conversion: draft != nil)
        buttons.removeAll(keepingCapacity: true)
        let words: [Candidate]
        if components {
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
                    displayPage(animated: false, preservingOffset: true)
                }
            }
        } else {
            words = input.candidates
        }
        let groups = filter == .all ? [CandidateGroup(words: words)]
            : HanIndex.bundled?.filter(words, mode: filter) ?? [CandidateGroup(words: words)]
        for group in groups {
            if let heading = group.heading { candidates.addHeading(heading) }
            for word in group.words {
                let button = candidates.addWord(word, number: input.number(for: word.index))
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
            }
        }
        if buttons.isEmpty, input.conversionText != nil {
            candidates.add(NSTextField(labelWithString: keyboardString("暂无转换结果")))
        } else if buttons.isEmpty {
            let reset = NSButton(title: keyboardString("显示全部候选"), target: self, action: #selector(resetFilter))
            reset.bezelStyle = .accessoryBarAction
            candidates.add(reset)
        }
        let kept = buttons.first { $0.word == previous }
        browsing = kept != nil
        let highlighted = input.highlight == 0 ? nil : buttons.first { input.number(for: $0.word.index) == input.highlight + 1 }
        focused = kept ?? highlighted ?? buttons.first
        focused?.current = true
        let frame = CandidateLayout.frame(fitting: candidates.contentSize, at: savedRect, in: screenBounds, gap: lineGap)
        guard !frame.isEmpty else { hide(); return }
        setFrame(frame, display: false)
        candidates.layoutSubtreeIfNeeded()
        if preservingOffset { candidates.restoreOffset(offset) }
        else { candidates.reveal(focused) }
        candidates.transition(animated: animated)
        invalidateShadow()
        orderFrontRegardless()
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
