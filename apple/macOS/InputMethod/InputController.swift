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
    @MainActor private lazy var panel = CandidatePanel()
    @MainActor private var marked = ""
    @MainActor private var filter = CandidateFilter.all
    @MainActor private var menuItems = [() -> Void]()
    private let replacement = NSRange(location: NSNotFound, length: 0)

    override func activateServer(_ sender: Any!) {
        super.activateServer(sender)
        MainActor.assumeIsolated { begin() }
    }

    override func deactivateServer(_ sender: Any!) {
        MainActor.assumeIsolated {
            input?.reset()
            input = nil
            panel.orderOut(nil)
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
            if let word = input.candidates.first { input.select(word.index) }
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
                menuItems.removeAll()
                quickMenu().popUp(positioning: nil, at: anchor().origin, in: nil)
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
        if let key = special[event.keyCode] {
            guard !input.preedit.isEmpty || !input.candidates.isEmpty else { return false }
            return input.key(key, modifiers: flags.contains(.shift) ? 1 : 0)
        }
        guard let chars = event.characters, chars.utf8.count == 1, let value = chars.utf8.first,
              (32...126).contains(value) else { return false }
        if value == 32, !input.preedit.isEmpty, let word = input.candidates.first {
            input.select(word.index)
            return true
        }
        return input.key(Int32(value), modifiers: flags.contains(.shift) ? 1 : 0)
    }

    @MainActor private func anchor() -> NSRect {
        var frame = NSRect.zero
        if let client = client() {
            let position = client.selectedRange().location
            _ = client.attributes(forCharacterIndex: position == NSNotFound ? 0 : position, lineHeightRectangle: &frame)
        }
        if !frame.origin.x.isFinite || !frame.origin.y.isFinite || frame == .zero { frame = NSRect(origin: NSEvent.mouseLocation, size: .zero) }
        return frame
    }

    @MainActor private func render() {
        guard let input, let client = client() else { return }
        if input.preedit != marked {
            marked = input.preedit
            let cursor = NSRange(location: marked.utf16.count, length: 0)
            client.setMarkedText(marked, selectionRange: cursor, replacementRange: replacement)
        }
        guard !input.candidates.isEmpty else { panel.orderOut(nil); return }
        let rect = anchor()
        guard let screen = NSScreen.screens.first(where: { $0.frame.contains(rect.origin) }) ?? NSScreen.main else { return }
        panel.show(input, at: rect, screen: screen, filter: filter)
    }

    @MainActor private func item(_ menu: NSMenu, _ title: String, checked: Bool = false, action: @escaping () -> Void) {
        let entry = menu.addItem(withTitle: title, action: #selector(performMenu), keyEquivalent: "")
        entry.target = self
        entry.tag = menuItems.count
        entry.state = checked ? .on : .off
        menuItems.append(action)
    }

    @objc @MainActor private func performMenu(_ sender: NSMenuItem) {
        if menuItems.indices.contains(sender.tag) { menuItems[sender.tag]() }
    }

    @MainActor private func submenu(_ name: String, in menu: NSMenu) -> NSMenu {
        let child = NSMenu(title: name)
        menu.addItem(withTitle: name, action: nil, keyEquivalent: "").submenu = child
        return child
    }

    @MainActor private func quickMenu() -> NSMenu {
        let menu = NSMenu()
        let catalog = KeyboardCatalog.bundled
        for (name, groups) in [(String(localized: "符号"), catalog?.symbols),
                               (String(localized: "表情"), catalog?.emoji),
                               (String(localized: "颜文字"), catalog?.emoticons)] {
            let category = submenu(name, in: menu)
            for group in groups ?? [] {
                let section = submenu(group.title, in: category)
                for value in group.items {
                    item(section, value) { [weak self] in self?.input?.insert(value) }
                }
            }
        }
        let defaults = KeyboardStorage.defaults
        if !defaults.bool(forKey: "disableClipboard") && !defaults.bool(forKey: "remoteInput") {
            let store = ClipStore(root: KeyboardStorage.sharedRoot)
            item(menu, String(localized: "粘贴并保存")) { [weak self] in
                guard let value = NSPasteboard.general.string(forType: .string) else { return }
                _ = try? store.add(value)
                self?.input?.insert(value)
            }
            for phrases in [false, true] {
                let sub = submenu(phrases ? String(localized: "常用语") : String(localized: "剪贴板"), in: menu)
                for clip in (try? store.entries(phrases: phrases)) ?? [] {
                    item(sub, String(clip.masked.prefix(40))) { [weak self] in self?.input?.insert(clip.text) }
                }
            }
        }
        return menu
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
        guard let input else { return menu }
        let defaults = KeyboardStorage.defaults
        item(menu, String(localized: "英文直输"), checked: input.isEnglish) { [weak input] in input?.toggleEnglish() }
        let schemes = submenu(String(localized: "输入方案"), in: menu)
        let order = defaults.stringArray(forKey: "schemaOrder") ?? []
        for key in order + input.schemas.keys.filter({ !order.contains($0) }).sorted() {
            guard let title = input.schemas[key] else { continue }
            item(schemes, title, checked: key == input.schemaID) { [weak input] in input?.switchSchema(key) }
        }
        for key in ["simplification", "full_shape", "ascii_punct"] {
            item(schemes, key, checked: input.option(key)) { [weak input] in
                guard let input else { return }
                input.setOption(key, enabled: !input.option(key))
            }
        }
        let modes = submenu(String(localized: "文字预测"), in: menu)
        for mode in PredictionMode.allCases {
            item(modes, NSLocalizedString(mode.rawValue, comment: ""), checked: mode == .preferred) { [weak input] in
                defaults.set(mode.rawValue, forKey: "predictionMode")
                input?.refresh()
            }
        }
        let filters = submenu(String(localized: "筛选候选"), in: menu)
        for (kind, name) in zip(CandidateFilter.allCases, ["全部", "单字", "部首", "笔画", "表情"]) {
            item(filters, NSLocalizedString(name, comment: ""), checked: filter == kind) { [weak self] in
                self?.filter = kind
                self?.render()
            }
        }
        menu.addItem(withTitle: String(localized: "快捷面板"), action: nil, keyEquivalent: "").submenu = quickMenu()
        menu.addItem(.separator())
        item(menu, String(localized: "设置…")) {
            guard let id = Bundle.main.object(forInfoDictionaryKey: "FuyaoSettingsID") as? String,
                  let url = NSWorkspace.shared.urlForApplication(withBundleIdentifier: id) else { return }
            NSWorkspace.shared.openApplication(at: url, configuration: .init())
        }
        return menu
    }
}
