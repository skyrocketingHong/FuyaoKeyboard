import AppKit
import Carbon
@preconcurrency import InputMethodKit
import KeyboardCore

@objc(FuyaoInputController)
// IMK declares legacy nonisolated entry points. Mutable state is main-actor isolated.
final class InputController: IMKInputController, @unchecked Sendable {
    private struct KeyEvent: Sendable {
        let keyCode: UInt16
        let modifierFlags: NSEvent.ModifierFlags
        let characters: String?
        let charactersIgnoringModifiers: String?

        var digit: Int? {
            guard let characters, characters.utf8.count == 1 else { return nil }
            return Int(characters)
        }
    }
    @MainActor private var input: InputSession?
    @MainActor private var panel: CandidatePanel?
    @MainActor private var candidateStyle = CandidateStyle()
    @MainActor private var systemWindowFailed = false
    @MainActor private var reposition: Task<Void, Never>?
    @MainActor private var lastAnchor: NSRect?
    @MainActor private var marked = ""
    @MainActor private var markedCaret = 0
    @MainActor private var filter = CandidateFilter.all
    @MainActor private var menuItems = [Int: () -> Void]()
    @MainActor private var menuTag = 0
    @MainActor private var quickMenu: QuickMenu?
    @MainActor private var shiftTap = ShiftKeyTap()
    private let replacement = NSRange(location: NSNotFound, length: 0)
    @MainActor private static var idleTraining: Task<Void, Never>?

    // The Mac input method can remain open when its settings window is closed.
    // Debounce confirmed commits across all input clients. New keystrokes cancel a fit.
    @MainActor private static func deferTraining() {
        idleTraining?.cancel()
        idleTraining = nil
        guard PersonalRanking.automaticAllowed else { return }
        idleTraining = Task(priority: .background) {
            defer { if !Task.isCancelled { idleTraining = nil } }
            do {
                try await Task.sleep(for: .seconds(45))
                try await PersonalRanking(root: KeyboardStorage.sharedRoot).trainWhenIdle()
            } catch { /* Cancellations and edits leave the prior model active. */ }
        }
    }

    override func activateServer(_ sender: Any!) {
        super.activateServer(sender)
        MainActor.assumeIsolated { begin() }
    }

    override func deactivateServer(_ sender: Any!) {
        MainActor.assumeIsolated { endSession() }
        super.deactivateServer(sender)
    }

    override func inputControllerWillClose() {
        MainActor.assumeIsolated { endSession() }
        super.inputControllerWillClose()
    }

    @MainActor private func endSession() {
        reposition?.cancel()
        lastAnchor = nil
        shiftTap = ShiftKeyTap()
        SourceMonitor.shared.blur(self)
        quickMenu?.dismiss()
        menuItems.removeAll()
        if let input { SystemCandidatePanel.shared.hide(for: input) }
        input?.reset()
        input = nil
        panel?.hide(immediately: true)
        panel = nil
    }

    override func recognizedEvents(_ sender: Any!) -> Int {
        let events: NSEvent.EventTypeMask = [.keyDown, .flagsChanged, .leftMouseDown, .rightMouseDown, .otherMouseDown, .scrollWheel]
        return Int(events.rawValue)
    }

    override func handle(_ event: NSEvent!, client sender: Any!) -> Bool {
        guard let event else { return false }
        guard event.type == .keyDown else {
            let flags = event.modifierFlags
            let key = event.type == .flagsChanged ? event.keyCode : nil
            let timestamp = event.timestamp
            MainActor.assumeIsolated {
                input?.dismissSuggestions()
                guard let key else { shiftTap.cancel(); return }
                SourceMonitor.shared.modifiersChanged(flags)
                let enabled = KeyboardStorage.defaults.object(forKey: ShiftKeyTap.preference) as? Bool ?? true
                guard shiftTap.flagsChanged(keyCode: key, flags: flags, timestamp: timestamp,
                                            enabled: enabled && !IsSecureEventInputEnabled() && NSEvent.pressedMouseButtons == 0),
                      let input, input.conversionText == nil, input.preedit.isEmpty, input.rawInput.isEmpty else { return }
                input.refresh()
                toggleLanguage(input)
            }
            return false
        }
        let key = KeyEvent(keyCode: event.keyCode, modifierFlags: event.modifierFlags,
                           characters: event.characters, charactersIgnoringModifiers: event.charactersIgnoringModifiers)
        return MainActor.assumeIsolated { handleKey(key) }
    }

    override func candidateSelectionChanged(_ candidateString: NSAttributedString!) {
        receiveCandidate(candidateString, confirmed: false)
    }

    override func candidateSelected(_ candidateString: NSAttributedString!) {
        receiveCandidate(candidateString, confirmed: true)
    }

    private func receiveCandidate(_ value: NSAttributedString?, confirmed: Bool) {
        let choice = SystemCandidateList.Choice(value)
        MainActor.assumeIsolated {
            guard let input else { return }
            SystemCandidatePanel.shared.receive(choice, for: input, confirmed: confirmed) {
                useFuyaoForCurrentComposition()
            }
        }
    }

    override func commitComposition(_ sender: Any!) {
        MainActor.assumeIsolated {
            guard let input, input.conversionText == nil else { return }
            guard !input.preedit.isEmpty else { input.dismissSuggestions(); return }
            let selected = SystemCandidatePanel.shared.selection(for: input) ?? panel?.selection
            let word = selected?.isConversion == false ? selected : input.candidates.first { !$0.isConversion }
            if let word { input.select(word.index, explicit: false) }
            else { input.insert(input.rawInput) }
        }
    }

    @MainActor private func begin() {
        shiftTap = ShiftKeyTap()
        systemWindowFailed = false
        guard let client = client() else { return }
        reposition?.cancel()
        lastAnchor = nil
        if let input { SystemCandidatePanel.shared.hide(for: input) }
        let session = InputSession(fullAccess: true, clientID: client.bundleIdentifier())
        input = session
        session.onChange = { [weak self] in self?.render() }
        session.onCommit = { [weak self] text in
            guard let self, let client = self.client() else { return false }
            self.reposition?.cancel()
            self.lastAnchor = nil
            self.marked = ""
            self.markedCaret = 0
            client.insertText(text, replacementRange: self.replacement)
            let range = client.selectedRange()
            let n = text.utf16.count
            guard !KeyboardStorage.defaults.bool(forKey: "remoteInput"), range.location != NSNotFound,
                  range.length == 0, range.location >= n else { return false }
            let confirmed = client.attributedSubstring(from: NSRange(location: range.location - n, length: n))?.string == text
            if confirmed { Self.deferTraining() }
            return confirmed
        }
        session.context = { [weak self] in
            guard let client = self?.client() else { return "" }
            let selected = client.selectedRange()
            let mark = client.markedRange()
            let end = mark.location == NSNotFound ? selected.location : mark.location
            guard end != NSNotFound, end > 0 else { return "" }
            let count = min(end, 64)
            return client.attributedSubstring(from: NSRange(location: end - count, length: count))?.string ?? ""
        }
        render()
        SourceMonitor.shared.focus(self)
    }

    @MainActor var sourceIsEnglish: Bool { input?.isEnglish == true }
    @MainActor var sourceCaret: NSRect? { lastAnchor ?? anchor() }

    @MainActor private func toggleLanguage(_ session: InputSession) {
        guard session === input else { return }
        session.toggleEnglish()
        SourceMonitor.shared.languageChanged()
    }

    @MainActor private func handleKey(_ event: KeyEvent) -> Bool {
        shiftTap.cancel()
        if Self.idleTraining != nil { Self.deferTraining() }
        if input == nil { begin() }
        guard let input else { return false }
        let flags = event.modifierFlags.intersection([.control, .option, .command, .shift])
        let defaults = KeyboardStorage.defaults
        input.refresh()
        if input.showingSuggestions, flags.isEmpty, !event.modifierFlags.contains(.function), event.keyCode == 49,
           panel?.acceptsInput == true, panel?.selection == input.candidates.first {
            return input.key(32)
        }
        // Plain typing goes through key() in one update. Cancel requests even
        // when a shortcut or an unhandled key will bypass the engine entirely.
        if !flags.isEmpty || event.keyCode == 49 || event.characters == " " || event.characters?.utf8.count != 1 {
            input.dismissSuggestions()
        }
        if flags == [.option], event.keyCode == 125 || event.keyCode == 126,
           panel?.setExpanded(event.keyCode == 125) == true { return true }
        if flags == [.control, .option] {
            let key = event.charactersIgnoringModifiers?.lowercased()
            if key == (defaults.string(forKey: "conversionKey") ?? "t") {
                toggleConversion(input)
                return true
            }
            if key == (defaults.string(forKey: "panelKey") ?? "k") {
                showQuickMenu(for: input)
                return true
            }
            if key == (defaults.string(forKey: "languageKey") ?? "j") {
                toggleLanguage(input)
                return true
            }
        }
        guard flags.subtracting(.shift).isEmpty else { input.endConversion(); return false }
        if let draft = input.conversionText {
            switch event.keyCode {
            case 53: input.endConversion()
            case 51: input.editConversion(String(draft.dropLast()))
            case 125, 126: _ = panel?.move(by: event.keyCode == 125 ? 1 : -1)
            case 36, 76:
                if let word = panel?.selection, word.isConversion { input.select(word.index) }
            default:
                if let text = event.characters, text.unicodeScalars.allSatisfy({ $0.value >= 32 && $0.value < 127 }) {
                    input.editConversion(draft + text)
                } else {
                    input.endConversion()
                    return false
                }
            }
            return true
        }
        if input.isEnglish { return false }
        let special: [UInt16: Int32] = [
            36: 0xff0d, 76: 0xff0d, 48: 0xff09, 51: 0xff08, 53: 0xff1b, 117: 0xffff,
            123: 0xff51, 124: 0xff53, 125: 0xff54, 126: 0xff52, 116: 0xff55, 121: 0xff56,
            115: 0xff50, 119: 0xff57
        ]
        if flags.isEmpty, let handled = handleSystemKey(event, input: input) { return handled }
        // Keep compact composition, T9 and scheme shortcuts on their existing paths.
        if let panel, panel.acceptsInput, panel.expanded, !input.showingSuggestions {
            if event.keyCode == 48, panel.cycleFilter(backward: flags.contains(.shift)) { return true }
            if flags.isEmpty, input.schemaID != "t9" {
                switch event.characters {
                case "=", "]": panel.moveRow(backward: false); return true
                case "-", "[": panel.moveRow(backward: true); return true
                default: break
                }
            }
        }
        if flags.isEmpty, !input.showingSuggestions, let panel, panel.acceptsInput {
            // Resolve the number against the exact displayed order, including ranked
            // paths and conversions. The underlying Rime IDs remain absolute.
            if let digit = event.digit, input.schemaID != "t9" {
                if let word = panel.shortcut(digit) {
                    if input.containsCandidate(word) { input.select(word.index) }
                    return true
                }
                // A filtered-out native candidate must not be picked by Rime.
                if panel.filtered { return true }
            }
            switch event.keyCode {
            case 53 where panel.expanded:
                return panel.setExpanded(false)
            case 125, 126:
                if panel.move(by: event.keyCode == 125 ? 1 : -1) { return true }
            case 36, 76, 49:
                let confirmFirst = event.keyCode == 49 && !input.preedit.isEmpty
                if (confirmFirst || panel.explicitSelection), let word = panel.selection, input.containsCandidate(word) {
                    input.select(word.index, explicit: panel.explicitSelection)
                    return true
                }
                if confirmFirst && panel.selection == nil && !input.candidates.isEmpty {
                    panel.selectFilter(.all)
                    return true
                }
            default: break
            }
        }
        // A missing anchor or unmatched number during fallback must never
        // select a different word from the engine's original page.
        if systemWindowFailed, flags.isEmpty, event.digit != nil, input.schemaID != "t9" { return true }
        if let key = special[event.keyCode] {
            guard !input.preedit.isEmpty || !input.candidates.isEmpty else {
                input.dismissSuggestions()
                return false
            }
            return input.key(key, modifiers: flags.contains(.shift) ? 1 : 0)
        }
        guard let chars = event.characters, chars.utf8.count == 1, let value = chars.utf8.first,
              (32...126).contains(value) else { input.dismissSuggestions(); return false }
        return input.key(Int32(value), modifiers: flags.contains(.shift) ? 1 : 0)
    }

    // Returning false offers the key to IMK. Nil continues through the
    // ordinary composition and Fuyao panel shortcuts.
    @MainActor private func handleSystemKey(_ event: KeyEvent, input: InputSession) -> Bool? {
        let system = SystemCandidatePanel.shared
        guard system.isCurrent(for: input) else { return nil }
        guard system.isVisible else {
            useFuyaoForCurrentComposition()
            return nil
        }
        if SystemCandidatePanel.selectionKeys.contains(Int(event.keyCode)) { return false }
        let word: Candidate?
        switch event.keyCode {
        case 123...126, 36, 76: return false
        case 49: word = system.selection(for: input)
        default:
            guard let digit = event.digit else { return nil }
            if candidateStyle.window == .systemGrid {
                // IMK grid lines are rows. Resolve keypad digits in Fuyao's
                // numbered list, never against the unranked Rime array.
                useFuyaoForCurrentComposition()
                return nil
            }
            word = system.shortcut(digit, for: input)
        }
        guard let word, input.containsCandidate(word) else {
            useFuyaoForCurrentComposition()
            return true
        }
        system.hide(for: input)
        input.select(word.index, explicit: event.keyCode != 49 || word != input.candidates.first)
        return true
    }

    @MainActor private func anchor() -> NSRect? {
        CandidateLayout.anchor(client: client(), marked: marked, caret: markedCaret, previous: lastAnchor)
    }

    @MainActor private func useFuyaoForCurrentComposition() {
        systemWindowFailed = true
        render()
    }

    @MainActor private func render() {
        guard let input, let client = client() else { return }
        if input.preedit.isEmpty { systemWindowFailed = false }
        let moved = input.preedit != marked || input.markedSelection.location != markedCaret
        if moved {
            // Capture the insertion point before the client replaces the selection.
            if marked.isEmpty { lastAnchor = anchor() }
            if input.preedit.isEmpty { lastAnchor = nil }
            marked = input.preedit
            markedCaret = input.markedSelection.location
            client.setMarkedText(marked, selectionRange: input.markedSelection, replacementRange: replacement)
        }
        guard !input.candidates.isEmpty || input.conversionText != nil else {
            reposition?.cancel()
            if marked.isEmpty { lastAnchor = nil }
            SystemCandidatePanel.shared.hide(for: input)
            panel?.hide()
            return
        }
        candidateStyle = CandidateStyle.load(KeyboardStorage.defaults.data(forKey: CandidateStyle.key) ?? Data())
        let system = SystemCandidatePanel.shared
        // Native selection keys must not consume T9 digits, conversion text
        // or the space-only post-commit suggestion. Custom filters need the grid.
        if !systemWindowFailed, let type = candidateStyle.window.panelType, filter == .all, input.conversionText == nil,
           !input.showingSuggestions, !input.preedit.isEmpty, input.schemaID != "t9", let server = server() {
            reposition?.cancel()
            panel?.hide(immediately: true)
            panel = nil
            if system.show(input, server: server, type: type, size: candidateStyle[.wordSize]) {
                // IMK positions its own window. Never reuse a stale line after wrapping
                // or switching back to a Fuyao filter.
                lastAnchor = nil
                if moved { SourceMonitor.shared.moved(self) }
                if !system.isVisible {
                    reposition = Task { @MainActor [weak self, weak input] in
                        do { try await Task.sleep(for: .milliseconds(50)) } catch { return }
                        guard !Task.isCancelled, let self, let input, self.input === input,
                              system.isCurrent(for: input), !system.isVisible else { return }
                        self.useFuyaoForCurrentComposition()
                    }
                }
                return
            }
            systemWindowFailed = true
        }
        system.hide(for: input)
        // Reuse the last valid line for both keystrokes and ranking updates.
        // Only the settled layout may move an existing panel to a different line.
        if let rect = lastAnchor ?? anchor() { present(input, at: rect) }
        if moved || lastAnchor == nil {
            reposition?.cancel()
            reposition = Task { @MainActor [weak self, weak input] in
                do { try await Task.sleep(for: .milliseconds(16)) } catch { return }
                guard !Task.isCancelled, let self, let input, self.input === input else { return }
                if let rect = self.anchor() {
                    if rect != self.lastAnchor { self.present(input, at: rect, positionOnly: true) }
                } else if self.lastAnchor == nil {
                    self.panel?.hide(immediately: true)
                }
            }
        }
    }

    @MainActor private func present(_ input: InputSession, at rect: NSRect, positionOnly: Bool = false) {
        let screens = NSScreen.screens
        guard let index = CandidateLayout.display(rect, in: screens.map(\.frame)) else {
            lastAnchor = nil
            panel?.hide(immediately: true)
            return
        }
        let screen = screens[index]
        if lastAnchor != rect { SourceMonitor.shared.moved(self, to: rect) }
        lastAnchor = rect
        if positionOnly, let panel, panel.acceptsInput {
            panel.reposition(at: rect, screen: screen)
            return
        }
        if panel == nil {
            let window = CandidatePanel()
            window.changeFilter = { [weak self] kind in
                self?.filter = kind
                self?.render()
            }
            panel = window
        }
        panel?.show(input, at: rect, screen: screen, filter: input.conversionText == nil ? filter : .all,
                    style: candidateStyle)
    }

    @MainActor private func item(_ menu: NSMenu, _ title: String, checked: Bool = false,
                                 symbol: String? = nil, shortcut: String = "", action: @escaping () -> Void) {
        let entry = menu.addItem(withTitle: title, action: #selector(performMenu), keyEquivalent: shortcut)
        if !shortcut.isEmpty { entry.keyEquivalentModifierMask = [.control, .option] }
        if let symbol { entry.image = MenuSymbol.image(symbol) }
        entry.target = self
        menuTag &+= 1
        entry.tag = menuTag
        entry.state = checked ? .on : .off
        menuItems[menuTag] = action
    }

    @objc @MainActor private func performMenu(_ sender: Any) {
        // IMK forwards a command dictionary. AppKit also supports direct target-action.
        let item = sender as? NSMenuItem ?? (sender as? NSDictionary)?[kIMKCommandMenuItemName] as? NSMenuItem
        guard let item else { return }
        menuItems[item.tag]?()
    }

    @MainActor private func submenu(_ name: String, symbol: String, detail: String? = nil, in menu: NSMenu) -> NSMenu {
        let child = NSMenu(title: name)
        let item = menu.addItem(withTitle: name, action: nil, keyEquivalent: "")
        item.image = MenuSymbol.image(symbol)
        item.subtitle = detail
        item.submenu = child
        return child
    }

    @MainActor private func toggleConversion(_ session: InputSession) {
        guard input === session else { return }
        if session.conversionText != nil { session.endConversion(); return }
        guard session.canConvert, let client = client() else { return }
        let range = client.selectedRange()
        let composing = !session.rawInput.isEmpty
        guard composing || range.length <= 576 else { return }
        let selection = composing || range.length == 0 || range.location == NSNotFound ? nil
            : client.attributedSubstring(from: range)?.string
        guard composing || range.length == 0 || selection?.utf16.count == range.length else { return }
        session.beginConversion(selection: selection) { [weak self, weak session] in
            guard let self, let session, input === session, let current = self.client(),
                  current.selectedRange() == range else { return false }
            return selection == nil || current.attributedSubstring(from: range)?.string == selection
        }
    }

    @MainActor private func showQuickMenu(for session: InputSession) {
        guard session === input, quickMenu == nil else { return }
        let quick = QuickMenu()
        quickMenu = quick
        quick.convert = { [weak self, weak session] in
            if let session { self?.toggleConversion(session) }
        }
        defer { quickMenu = nil }
        quick.show(for: session, at: anchor()?.origin ?? NSEvent.mouseLocation)
    }

    override func menu() -> NSMenu! {
        // IMK asks synchronously on the application thread. NSMenu cannot cross actors.
        nonisolated(unsafe) var result: NSMenu?
        MainActor.assumeIsolated { result = buildMenu() }
        return result
    }

    @MainActor private func buildMenu() -> NSMenu {
        shiftTap.cancel()
        input?.dismissSuggestions()
        menuItems.removeAll()
        let menu = NSMenu()
        if let input {
            addInputCommands(to: menu, for: input)
            menu.addItem(.separator())
        }
        let monitor = SourceMonitor.shared
        let locked = monitor.locked
        if monitor.canLock {
            item(menu, locked ? keyboardString("解除此应用的输入法锁定") : keyboardString("锁定此应用的输入法"),
                 symbol: locked ? "lock.open" : "keyboard.lock") { monitor.toggleLock() }
        }
        item(menu, keyboardString("显示输入法提示"), checked: SourceOptions.current.showIndicator,
             symbol: "character.cursor.ibeam") { monitor.toggleIndicator() }
        item(menu, keyboardString("输入法切换与提示"), symbol: "keyboard.badge.ellipsis") {
            Self.openSettings(sources: true)
        }
        menu.addItem(.separator())
        if DeviceKeychain.personal.needsAuthorization {
            item(menu, keyboardString("授权访问个人数据…"), symbol: "key") {
                // Avoid blocking IMK while the user responds to the system prompt.
                // The menu keeps this command until a silent read succeeds.
                Task { try? await DeviceKeychain.personal.authorize() }
            }
        }
        item(menu, keyboardString("设置…"), symbol: "gearshape") { Self.openSettings() }
        return menu
    }

    @MainActor static func openSettings(mode: InputMode? = nil, sources: Bool = false) {
        guard let id = Bundle.main.object(forInfoDictionaryKey: "FuyaoSettingsID") as? String,
              let url = NSWorkspace.shared.urlForApplication(withBundleIdentifier: id) else { return }
        if let mode { KeyboardStorage.defaults.set(mode.rawValue, forKey: "requestedInputMode") }
        if sources { KeyboardStorage.defaults.set(true, forKey: "requestedSourceSettings") }
        NSWorkspace.shared.openApplication(at: url, configuration: .init())
    }

    @MainActor private func addInputCommands(to menu: NSMenu, for input: InputSession) {
        let defaults = KeyboardStorage.defaults
        item(menu, keyboardString("英文直输"), checked: input.isEnglish, symbol: "abc",
             shortcut: defaults.string(forKey: "languageKey") ?? "j") { [weak self, weak input] in
            if let input { self?.toggleLanguage(input) }
        }
        let order = defaults.stringArray(forKey: "schemaOrder") ?? []
        let installed = input.schemas
        let schemes = submenu(keyboardString("输入方案"), symbol: "character.book.closed",
                              detail: installed[input.schemaID], in: menu)
        var seen = Set<String>()
        for key in order + installed.keys.sorted() {
            guard let title = installed[key], seen.insert(key).inserted else { continue }
            item(schemes, title, checked: key == input.schemaID, symbol: key == "t9" ? "number" : "keyboard") { [weak input] in
                input?.switchSchema(key)
                SourceMonitor.shared.languageChanged()
            }
        }
        if schemes.numberOfItems > 0 { schemes.addItem(.separator()) }
        let optionSymbols = ["simplification": "character", "full_shape": "arrow.left.and.right", "ascii_punct": "text.quote"]
        for key in SchemaOptions.standard {
            item(schemes, SchemaOptions.title(key), checked: input.option(key), symbol: optionSymbols[key]) { [weak input] in
                guard let input else { return }
                input.setOption(key, enabled: !input.option(key))
            }
        }
        let store = SchemeStore.shared
        let snapshot = store.active
        let applied = snapshot?.input ?? .initial()
        let modes = submenu(keyboardString("输入模式"), symbol: "brain",
                            detail: keyboardString(applied.mode.title), in: menu)
        for mode in InputMode.allCases {
            item(modes, keyboardString(mode.title), checked: mode == applied.mode, symbol: MenuSymbol.mode(mode)) { [weak input] in
                guard mode != applied.mode else { return }
                var next = applied
                next.mode = mode
                Task { @MainActor in
                    do {
                        try await store.configure(next, for: snapshot?.id, mayDeploy: false)
                        input?.refresh()
                    } catch SchemeError.requiresSettings {
                        Self.openSettings(mode: mode)
                    } catch { NSSound.beep() }
                }
            }
        }
        let selected = panel?.acceptsInput == true ? panel?.activeFilter : filter
        let detail = selected == .all ? nil : keyboardString(selected?.title ?? CandidateTab.components.title)
        let filters = submenu(keyboardString("筛选候选"), symbol: "line.3.horizontal.decrease.circle",
                              detail: detail, in: menu)
        for kind in CandidateFilter.allCases {
            item(filters, keyboardString(kind.title), checked: selected == kind, symbol: MenuSymbol.filter(kind)) { [weak self] in
                guard let self else { return }
                if let panel { panel.selectFilter(kind) }
                else { filter = kind; render() }
            }
        }
        if input.canConvert {
            item(menu, keyboardString("转换工具"), checked: input.conversionText != nil,
                 symbol: "arrow.triangle.2.circlepath", shortcut: defaults.string(forKey: "conversionKey") ?? "t") {
                [weak self, weak input] in
                if let input { self?.toggleConversion(input) }
            }
        }
        item(menu, keyboardString("快捷面板"), symbol: "square.grid.2x2",
             shortcut: defaults.string(forKey: "panelKey") ?? "k") { [weak self, weak input] in
            guard let input else { return }
            self?.showQuickMenu(for: input)
        }
    }
}
