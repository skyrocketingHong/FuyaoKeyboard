import AppKit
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
    }
    @MainActor private var input: InputSession?
    @MainActor private var panel: CandidatePanel?
    @MainActor private var marked = ""
    @MainActor private var markedCaret = 0
    @MainActor private var filter = CandidateFilter.all
    @MainActor private var menuItems = [Int: () -> Void]()
    @MainActor private var menuTag = 0
    @MainActor private var quickMenu: QuickMenu?
    private let replacement = NSRange(location: NSNotFound, length: 0)

    override func activateServer(_ sender: Any!) {
        super.activateServer(sender)
        MainActor.assumeIsolated { begin() }
    }

    override func deactivateServer(_ sender: Any!) {
        MainActor.assumeIsolated {
            quickMenu?.dismiss()
            menuItems.removeAll()
            input?.reset()
            input = nil
            panel?.hide()
            panel = nil
        }
        super.deactivateServer(sender)
    }

    override func recognizedEvents(_ sender: Any!) -> Int {
        Int(NSEvent.EventTypeMask.keyDown.rawValue)
    }

    override func handle(_ event: NSEvent!, client sender: Any!) -> Bool {
        guard let event, event.type == .keyDown else { return false }
        let key = KeyEvent(keyCode: event.keyCode, modifierFlags: event.modifierFlags,
                           characters: event.characters, charactersIgnoringModifiers: event.charactersIgnoringModifiers)
        return MainActor.assumeIsolated { handleKey(key) }
    }

    override func commitComposition(_ sender: Any!) {
        MainActor.assumeIsolated {
            guard let input, !input.preedit.isEmpty else { return }
            if let word = panel?.selection ?? input.candidates.first { input.select(word.index) }
            else { input.insert(input.rawInput) }
        }
    }

    @MainActor private func begin() {
        guard let client = client() else { return }
        let session = InputSession(fullAccess: true, clientID: client.bundleIdentifier())
        input = session
        session.onChange = { [weak self] in self?.render() }
        session.onCommit = { [weak self] text in
            guard let self, let client = self.client() else { return false }
            self.marked = ""
            self.markedCaret = 0
            client.insertText(text, replacementRange: self.replacement)
            let range = client.selectedRange()
            let n = text.utf16.count
            guard !KeyboardStorage.defaults.bool(forKey: "remoteInput"), range.location != NSNotFound,
                  range.length == 0, range.location >= n else { return false }
            return client.attributedSubstring(from: NSRange(location: range.location - n, length: n))?.string == text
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
    }

    @MainActor private func handleKey(_ event: KeyEvent) -> Bool {
        if input == nil { begin() }
        guard let input else { return false }
        let flags = event.modifierFlags.intersection([.control, .option, .command, .shift])
        let defaults = KeyboardStorage.defaults
        if flags == [.control, .option] {
            let key = event.charactersIgnoringModifiers?.lowercased()
            if key == (defaults.string(forKey: "panelKey") ?? "k") {
                showQuickMenu(for: input)
                return true
            }
            if key == (defaults.string(forKey: "languageKey") ?? "j") {
                input.toggleEnglish()
                return true
            }
        }
        guard flags.subtracting(.shift).isEmpty else { return false }
        input.refresh()
        if input.isEnglish { return false }
        let special: [UInt16: Int32] = [
            36: 0xff0d, 76: 0xff0d, 48: 0xff09, 51: 0xff08, 53: 0xff1b, 117: 0xffff,
            123: 0xff51, 124: 0xff53, 125: 0xff54, 126: 0xff52, 116: 0xff55, 121: 0xff56,
            115: 0xff50, 119: 0xff57
        ]
        if flags.isEmpty, let panel {
            switch event.keyCode {
            case 125, 126:
                if panel.move(by: event.keyCode == 125 ? 1 : -1) { return true }
            case 36, 76, 49:
                let confirmFirst = event.keyCode == 49 && !input.preedit.isEmpty
                if (confirmFirst || panel.browsing), let word = panel.selection, input.candidates.contains(word) {
                    input.select(word.index)
                    return true
                }
                if confirmFirst && panel.selection == nil && !input.candidates.isEmpty {
                    filter = .all
                    render()
                    return true
                }
            default: break
            }
        }
        if let key = special[event.keyCode] {
            guard !input.preedit.isEmpty || !input.candidates.isEmpty else { return false }
            return input.key(key, modifiers: flags.contains(.shift) ? 1 : 0)
        }
        guard let chars = event.characters, chars.utf8.count == 1, let value = chars.utf8.first,
              (32...126).contains(value) else { return false }
        return input.key(Int32(value), modifiers: flags.contains(.shift) ? 1 : 0)
    }

    @MainActor private func anchor() -> NSRect {
        var frame = NSRect.zero
        if let client = client() {
            let position = client.selectedRange().location
            _ = client.attributes(forCharacterIndex: position == NSNotFound ? 0 : position, lineHeightRectangle: &frame)
        }
        if frame == .zero || !frame.minX.isFinite || !frame.minY.isFinite ||
            !frame.maxX.isFinite || !frame.maxY.isFinite {
            frame = NSRect(origin: NSEvent.mouseLocation, size: .zero)
        }
        return frame
    }

    @MainActor private func render() {
        guard let input, let client = client() else { return }
        if input.preedit != marked || input.markedSelection.location != markedCaret {
            marked = input.preedit
            markedCaret = input.markedSelection.location
            client.setMarkedText(marked, selectionRange: input.markedSelection, replacementRange: replacement)
        }
        guard !input.candidates.isEmpty else { panel?.hide(); return }
        let rect = anchor()
        let screens = NSScreen.screens
        guard let screen = screens.first(where: { $0.frame.contains(rect.origin) })
                ?? screens.first(where: { $0.frame.intersects(rect) })
                ?? screens.first(where: { $0.frame.contains(NSEvent.mouseLocation) }) ?? NSScreen.main else { return }
        if panel == nil {
            let window = CandidatePanel()
            window.clearFilter = { [weak self] in
                self?.filter = .all
                self?.render()
            }
            panel = window
        }
        panel?.show(input, at: rect, screen: screen, filter: filter)
    }

    @MainActor private func item(_ menu: NSMenu, _ title: String, checked: Bool = false,
                                 symbol: String? = nil, shortcut: String = "", action: @escaping () -> Void) {
        let entry = menu.addItem(withTitle: title, action: #selector(performMenu), keyEquivalent: shortcut)
        if !shortcut.isEmpty { entry.keyEquivalentModifierMask = [.control, .option] }
        if let symbol { entry.image = NSImage(systemSymbolName: symbol, accessibilityDescription: nil) }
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

    @MainActor private func submenu(_ name: String, in menu: NSMenu) -> NSMenu {
        let child = NSMenu(title: name)
        menu.addItem(withTitle: name, action: nil, keyEquivalent: "").submenu = child
        return child
    }

    @MainActor private func showQuickMenu(for session: InputSession) {
        guard session === input, quickMenu == nil else { return }
        let quick = QuickMenu()
        quickMenu = quick
        defer { quickMenu = nil }
        quick.show(for: session, at: anchor().origin)
    }

    override func menu() -> NSMenu! {
        // IMK asks synchronously on the application thread. NSMenu cannot cross actors.
        nonisolated(unsafe) var result: NSMenu?
        MainActor.assumeIsolated { result = buildMenu() }
        return result
    }

    @MainActor private func buildMenu() -> NSMenu {
        menuItems.removeAll()
        let menu = NSMenu()
        if let input {
            addInputCommands(to: menu, for: input)
            menu.addItem(.separator())
        }
        item(menu, String(localized: "设置…"), symbol: "gearshape") {
            guard let id = Bundle.main.object(forInfoDictionaryKey: "FuyaoSettingsID") as? String,
                  let url = NSWorkspace.shared.urlForApplication(withBundleIdentifier: id) else { return }
            NSWorkspace.shared.openApplication(at: url, configuration: .init())
        }
        return menu
    }

    @MainActor private func addInputCommands(to menu: NSMenu, for input: InputSession) {
        let defaults = KeyboardStorage.defaults
        item(menu, String(localized: "英文直输"), checked: input.isEnglish,
             shortcut: defaults.string(forKey: "languageKey") ?? "j") { [weak input] in input?.toggleEnglish() }
        let schemes = submenu(String(localized: "输入方案"), in: menu)
        let order = defaults.stringArray(forKey: "schemaOrder") ?? []
        let installed = input.schemas
        for key in order + installed.keys.filter({ !order.contains($0) }).sorted() {
            guard let title = installed[key] else { continue }
            item(schemes, title, checked: key == input.schemaID) { [weak input] in input?.switchSchema(key) }
        }
        if schemes.numberOfItems > 0 { schemes.addItem(.separator()) }
        for key in SchemaOptions.standard {
            item(schemes, SchemaOptions.title(key), checked: input.option(key)) { [weak input] in
                guard let input else { return }
                input.setOption(key, enabled: !input.option(key))
            }
        }
        let modes = submenu(String(localized: "文字预测"), in: menu)
        for mode in PredictionMode.allCases {
            item(modes, String(localized: mode.title), checked: mode == .preferred) { [weak input] in
                defaults.set(mode.rawValue, forKey: "predictionMode")
                input?.refresh()
            }
        }
        let filters = submenu(String(localized: "筛选候选"), in: menu)
        for kind in CandidateFilter.allCases {
            item(filters, String(localized: kind.title), checked: filter == kind) { [weak self] in
                self?.filter = kind
                self?.render()
            }
        }
        item(menu, String(localized: "快捷面板"), symbol: "square.grid.2x2",
             shortcut: defaults.string(forKey: "panelKey") ?? "k") { [weak self, weak input] in
            guard let input else { return }
            self?.showQuickMenu(for: input)
        }
    }
}
