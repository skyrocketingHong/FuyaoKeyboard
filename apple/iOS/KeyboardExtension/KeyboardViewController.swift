// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import UIKit

private final class KeyboardInputView: UIInputView, UIInputViewAudioFeedback {
    var enableInputClicksWhenVisible: Bool { true }
}

private struct Field: Equatable {
    let document: UUID
    let fullAccess: Bool
    let sensitive: Bool
    let remote: Bool
    let search: Bool
    let kind: KeyField
    let returnKey: UIReturnKeyType
    let capitalization: UITextAutocapitalizationType
    let clipboard: Bool

    @MainActor init(_ proxy: UITextDocumentProxy, fullAccess: Bool) {
        document = proxy.documentIdentifier
        self.fullAccess = fullAccess
        let defaults = KeyboardStorage.defaults
        let content = proxy.textContentType ?? nil
        let confidential: [UITextContentType] = [
            .password, .newPassword, .oneTimeCode, .creditCardNumber, .creditCardSecurityCode,
            .creditCardExpiration, .creditCardExpirationMonth, .creditCardExpirationYear, .creditCardName,
            .creditCardGivenName, .creditCardMiddleName, .creditCardFamilyName, .telephoneNumber
        ]
        let numeric: [UIKeyboardType] = [.numberPad, .asciiCapableNumberPad, .decimalPad, .phonePad, .namePhonePad]
        sensitive = proxy.isSecureTextEntry == true || content.map(confidential.contains) == true ||
            numeric.contains(proxy.keyboardType ?? .default)
        remote = defaults.bool(forKey: "remoteInput") || proxy.keyboardType == .emailAddress ||
            proxy.keyboardType == .URL || content == .emailAddress || content == .URL || content == .username
        returnKey = proxy.returnKeyType ?? .default
        search = returnKey == .search || proxy.keyboardType == .webSearch
        clipboard = !sensitive && !remote && !defaults.bool(forKey: "disableClipboard")
        capitalization = proxy.autocapitalizationType ?? .none
        kind = switch proxy.keyboardType {
        case .emailAddress: .email
        case .URL: .url
        case .numberPad, .asciiCapableNumberPad: .numbers
        case .decimalPad: .decimal
        case .phonePad, .namePhonePad: .phone
        case .numbersAndPunctuation: .punctuation
        default: .text
        }
    }

    var mayReadContext: Bool { !sensitive && !remote && !search }

    var title: String {
        switch returnKey {
        case .go: keyboardString("前往")
        case .join: keyboardString("加入")
        case .next: keyboardString("下一项")
        case .route: keyboardString("路线")
        case .search, .google, .yahoo: keyboardString("搜索")
        case .send: keyboardString("发送")
        case .done: keyboardString("完成")
        case .emergencyCall: keyboardString("紧急呼叫")
        case .continue: keyboardString("继续")
        default: keyboardString("换行")
        }
    }
}

final class KeyboardViewController: UIInputViewController {
    private enum Page: Equatable {
        case keyboard, picker(PickerKind), search, expanded, options, schemes, clips(Bool), parts, notice
    }

    private let keys = KeyboardSurface()
    private let picker = PickerPanel()
    private let primary = KeyboardBar()
    private let secondary = KeyboardBar()
    private let panel = KeyboardPanel()
    private var height: NSLayoutConstraint!
    private var traits = KeyTraits()
    private var field: Field?
    private var host: InputSession?
    private var search: InputSession?
    private var input: InputSession? { search ?? host }
    private var page = Page.keyboard
    private var overrideField: KeyField?
    private var lastShift: TimeInterval = 0
    private var marked = ""
    private var editingProxy = false
    private var filter = CandidateFilter.all
    private var prefix = ""
    private var query = ""
    private var keywords: EmojiKeywords?
    private var emoji = [String]()
    private var emojiNames = [String: String]()
    private var searchTask: Task<Void, Never>?
    private var selectedClip: ClipEntry?
    private var selectedTokens = Set<Int>()
    private var message = ""
    private var hasSecondBar = false
    private var collapsed = false
    private var isTrackingCandidate = false
    private lazy var haptics = UISelectionFeedbackGenerator(view: view)

    override func loadView() {
        let root = KeyboardInputView(frame: .zero, inputViewStyle: .keyboard)
        root.allowsSelfSizing = true
        inputView = root
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        hasDictationKey = false
        height = view.heightAnchor.constraint(equalToConstant: 260)
        height.priority = UILayoutPriority(999)
        height.isActive = true
        view.clipsToBounds = true
        for child in [keys, panel, picker, primary, secondary] { view.addSubview(child) }
        keys.installGlobe = { [weak self] button in self?.installGlobe(button) }
        keys.action = { [weak self] action in self?.dispatch(action) }
        keys.cursor = { [weak self] amount in self?.move(amount) }
        keys.feedback = { [weak self] in self?.feedback() }
        keys.tracking = { [weak self] value in self?.input?.setTracking(value) }
        picker.back = { [weak self] in self?.show(.keyboard) }
        picker.delete = { [weak self] in self?.dispatch(.delete) }
        picker.flick = { [weak self] action in self?.dispatch(action) }
        picker.select = { [weak self] value in self?.dispatch(.literal(value)) }
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        beginField()
    }

    override func viewWillDisappear(_ animated: Bool) {
        endField()
        Task { await ModelStore.shared.unload() }
        super.viewWillDisappear(animated)
    }

    override func didReceiveMemoryWarning() {
        super.didReceiveMemoryWarning()
        if page == .search || !picker.isHidden { show(.keyboard) }
        keywords = nil
        emoji = []
        emojiNames = [:]
        if let host { host.memoryWarning() }
        else { Task { await ModelStore.shared.unload() } }
    }

    private func beginField() {
        endField()
        let next = Field(textDocumentProxy, fullAccess: hasFullAccess)
        field = next
        traits.preferences = .load(from: KeyboardStorage.defaults)
        traits.literalReturn = next.returnKey == .default
        traits.returnTitle = next.title
        traits.globe = needsInputModeSwitchKey
        traits.shift = .off
        overrideField = nil
        let session = InputSession(fullAccess: next.fullAccess, sensitive: next.sensitive, remote: next.search || next.remote)
        host = session
        session.context = { [weak self] in
            guard let self, next.mayReadContext, self.matches(next) else { return "" }
            var text = self.textDocumentProxy.documentContextBeforeInput ?? ""
            if !self.marked.isEmpty, text.hasSuffix(self.marked) { text.removeLast(self.marked.count) }
            return String(text.suffix(128))
        }
        session.onCommit = { [weak self] text in self?.commit(text, to: next) ?? false }
        session.onChange = { [weak self] in self?.refresh() }
        setAppearance()
        autocapitalize()
        refresh()
    }

    private func endField() {
        host?.onChange = nil
        host?.onCommit = nil
        host?.context = nil
        clearMark()
        stopSearch()
        keys.cancelTouches()
        picker.close()
        host?.reset()
        host = nil
        field = nil
        page = .keyboard
        selectedClip = nil
        selectedTokens.removeAll()
        panel.set([])
        primary.set([])
        secondary.set([])
        isTrackingCandidate = false
    }

    private func matches(_ field: Field) -> Bool {
        field.document == textDocumentProxy.documentIdentifier && field.fullAccess == hasFullAccess &&
            field == self.field && field == Field(textDocumentProxy, fullAccess: hasFullAccess)
    }

    private func validate() -> Bool {
        guard let field else { return false }
        guard Field(textDocumentProxy, fullAccess: hasFullAccess) == field else {
            beginField()
            return false
        }
        return true
    }

    private func setAppearance() {
        overrideUserInterfaceStyle = switch textDocumentProxy.keyboardAppearance {
        case .dark: .dark
        case .light: .light
        default: .unspecified
        }
    }

    override func textDidChange(_ textInput: UITextInput?) {
        super.textDidChange(textInput)
        guard !editingProxy, validate() else { return }
        setAppearance()
        autocapitalize()
        refresh()
    }

    override func selectionDidChange(_ textInput: UITextInput?) {
        super.selectionDidChange(textInput)
        guard !editingProxy, validate() else { return }
        // Host selection changes invalidate the old composition and all pending predictions.
        if !marked.isEmpty {
            editingProxy = true
            textDocumentProxy.unmarkText()
            marked = ""
            editingProxy = false
        }
        host?.reset()
        if page != .keyboard { show(.keyboard) }
        autocapitalize()
        refresh()
    }

    private func commit(_ text: String, to target: Field) -> Bool {
        guard !text.isEmpty, matches(target) else { return false }
        editingProxy = true
        defer { editingProxy = false }
        let before = target.mayReadContext ? textDocumentProxy.documentContextBeforeInput : nil
        // insertText replaces a marked range. Unmarking it first commits the raw spelling too.
        textDocumentProxy.insertText(text)
        marked = ""
        guard target.mayReadContext, matches(target),
              let after = textDocumentProxy.documentContextBeforeInput else { return false }
        return before != after && after.hasSuffix(text)
    }

    private func clearMark() {
        guard !marked.isEmpty else { return }
        defer { marked = "" }
        guard field?.document == textDocumentProxy.documentIdentifier else { return }
        editingProxy = true
        textDocumentProxy.setMarkedText("", selectedRange: NSRange(location: 0, length: 0))
        textDocumentProxy.unmarkText()
        editingProxy = false
    }

    private func updateMarkedText() {
        guard let field, let host, traits.preferences.inlinePreedit, field.mayReadContext,
              matches(field), !editingProxy, host.preedit != marked else { return }
        guard !host.preedit.isEmpty else { clearMark(); return }
        editingProxy = true
        marked = host.preedit
        textDocumentProxy.setMarkedText(marked, selectedRange: NSRange(location: marked.utf16.count, length: 0))
        editingProxy = false
    }

    private func autocapitalize() {
        guard let field, field.mayReadContext, input?.isEnglish == true, traits.shift != .locked,
              page == .keyboard, field.kind == .text else { return }
        let before = textDocumentProxy.documentContextBeforeInput
        let upper: Bool
        switch field.capitalization {
        case .allCharacters: upper = true
        case .words: upper = before?.last?.isWhitespace ?? before?.isEmpty == true
        case .sentences:
            let stripped = before?.trimmingCharacters(in: .whitespaces)
            upper = before?.isEmpty == true || before?.last == "\n" ||
                (before?.last?.isWhitespace == true && stripped?.last.map { ".!?。！？".contains($0) } == true)
        default: upper = false
        }
        traits.shift = upper ? .once : .off
    }

    private func setTraits() {
        guard let field, let input else { return }
        let id = input.schemaID.lowercased().replacingOccurrences(of: "-", with: "_")
        let name = input.schemas[input.schemaID] ?? ""
        let numeric = id == "t9" || id.hasSuffix("_t9") || name.contains("九键")
        let base = search == nil ? field.kind : KeyField.text
        traits.field = overrideField ?? (numeric && !input.isEnglish && base == .text ? .numbers : base)
        traits.english = input.isEnglish
        traits.globe = needsInputModeSwitchKey
        keys.configure(traits)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        let area = view.safeAreaLayoutGuide.layoutFrame
        let wide = traitCollection.userInterfaceIdiom == .pad && area.width >= 600
        let landscape = traitCollection.verticalSizeClass == .compact
        if traits.wide != wide || traits.landscape != landscape || traits.globe != needsInputModeSwitchKey {
            traits.wide = wide
            traits.landscape = landscape
            traits.globe = needsInputModeSwitchKey
            refresh()
            if case .picker(let kind) = page { openPicker(kind) }
        }
        let bar: CGFloat = landscape ? 36 : 44
        let extra: CGFloat = hasSecondBar ? (landscape ? 32 : 40) : 0
        let body: CGFloat = wide ? (traits.preferences.split ? 276 : 300) : landscape ? 164 : 216
        let requested = bar + extra + body + view.safeAreaInsets.bottom
        if height.constant != requested { height.constant = requested }
        primary.frame = CGRect(x: area.minX, y: area.minY, width: area.width, height: bar)
        secondary.frame = CGRect(x: area.minX, y: area.minY + bar, width: area.width, height: extra)
        let frame = CGRect(x: area.minX, y: area.minY + bar + extra, width: area.width, height: max(0, area.height - bar - extra))
        for child in [keys, panel, picker] { child.frame = frame }
    }

    private func feedback() {
        if traits.preferences.sound { UIDevice.current.playInputClick() }
        if traits.preferences.haptics { haptics.selectionChanged() }
    }

    private func move(_ amount: Int) {
        guard validate(), let input else { return }
        if !input.preedit.isEmpty {
            for _ in 0..<abs(amount) { _ = input.key(amount < 0 ? 0xff51 : 0xff53) }
        } else if search == nil {
            textDocumentProxy.adjustTextPosition(byCharacterOffset: amount)
        }
    }

    private func dispatch(_ action: KeyStroke) {
        guard validate(), let session = input else { return }
        switch action {
        case .key(let text):
            if text.unicodeScalars.count == 1, let scalar = text.unicodeScalars.first {
                let code = scalar.value > 255 ? scalar.value | 0x0100_0000 : scalar.value
                if !session.key(Int32(code)) { session.insert(text) }
            } else { session.insert(text) }
            if traits.shift == .once { traits.shift = .off }
        case .literal(let text): session.insert(text)
        case .space:
            if !session.key(0x20) { session.insert(" ") }
        case .tab:
            if !session.key(0xff09) { session.insert("\t") }
        case .second:
            if session.candidates.count > 1 { session.select(session.candidates[1].index) }
        case .delete:
            if !session.key(0xff08) {
                if search != nil {
                    if !query.isEmpty { query.removeLast() }
                } else { textDocumentProxy.deleteBackward() }
            }
        case .enter, .submit:
            if !session.key(0xff0d), search == nil { session.insert("\n") }
        case .numbers: overrideField = .numbers
        case .letters: overrideField = .text
        case .shift:
            let now = ProcessInfo.processInfo.systemUptime
            traits.shift = now - lastShift < 0.35 ? .locked : (traits.shift == .off ? .once : .off)
            lastShift = now
        case .lock: traits.shift = .locked
        case .language:
            overrideField = nil
            traits.shift = .off
            session.toggleEnglish()
        case .schemes:
            if search != nil { session.toggleEnglish() }
            else { show(.schemes); return }
        case .nextSchema:
            let ids = orderedSchemas(session)
            if let index = ids.firstIndex(of: session.schemaID), index + 1 < ids.count, !session.isEnglish {
                session.switchSchema(ids[index + 1])
            } else if !session.isEnglish || ids.isEmpty { session.toggleEnglish() }
            else if let first = ids.first { session.switchSchema(first) }
            overrideField = nil
        case .symbols, .emoji:
            guard search == nil else { return }
            show(.picker(action == .symbols ? .symbols : .emoji))
            return
        case .copy, .paste: clipboardAction(action)
        case .globe: advanceToNextInputMode()
        }
        if action == .space || action == .enter || action == .delete || action == .language ||
            field?.capitalization == .allCharacters { autocapitalize() }
        refresh()
    }

    private func orderedSchemas(_ session: InputSession) -> [String] {
        let saved = KeyboardStorage.defaults.stringArray(forKey: "schemaOrder") ?? []
        return saved.filter { session.schemas[$0] != nil } + session.schemas.keys.filter { !saved.contains($0) }.sorted()
    }

    private func installGlobe(_ button: UIControl) {
        button.addTarget(self, action: #selector(handleInputModeList(from:with:)), for: .allTouchEvents)
    }

    private func globe() -> UIButton? {
        guard needsInputModeSwitchKey else { return nil }
        let button = UIButton(type: .system)
        button.tintColor = .label
        button.setImage(UIImage(systemName: "globe"), for: .normal)
        button.accessibilityLabel = keyboardString("切换键盘")
        installGlobe(button)
        return button
    }

    private func button(_ title: String, _ icon: String? = nil,
                        action: @escaping (KeyboardViewController) -> Void) -> UIButton {
        keyboardButton(title, image: icon) { [weak self] in
            guard let self, validate() else { return }
            feedback()
            action(self)
        }
    }

    private func backButton() -> UIButton {
        button(keyboardString("返回键盘"), "chevron.down") { $0.show(.keyboard) }
    }

    private func show(_ next: Page) {
        if page == .search && next != .search { stopSearch() }
        if case .picker = page { picker.close() }
        if next != .parts {
            selectedClip = nil
            selectedTokens.removeAll()
        }
        page = next
        if next == .expanded {
            filter = .all
            prefix = ""
            if let host, host.page > 0 {
                for _ in 0..<host.page { host.changePage(backward: true) }
            }
        }
        keys.cancelTouches()
        if case .picker(let kind) = next { openPicker(kind) }
        if next == .search { startSearch() }
        refresh()
    }

    private func openPicker(_ kind: PickerKind) {
        picker.open(kind, traits: traits, remember: field?.mayReadContext == true)
    }

    private func refresh() {
        guard let input, let field, matches(field) else { return }
        setTraits()
        updateMarkedText()
        if page == .expanded && input.preedit.isEmpty && input.candidates.isEmpty { page = .keyboard }
        keys.isHidden = page != .keyboard && page != .search
        picker.isHidden = true
        panel.isHidden = true
        hasSecondBar = false
        switch page {
        case .keyboard:
            if !input.preedit.isEmpty {
                preeditBar(input)
                candidates(input, in: secondary)
            } else if !input.candidates.isEmpty {
                candidates(input, in: primary)
            } else {
                let toggle = button(collapsed ? keyboardString("展开工具") : keyboardString("收起工具"),
                                    collapsed ? "chevron.right" : "chevron.left") { controller in
                    controller.collapsed.toggle()
                    controller.refresh()
                }
                let hide = button(keyboardString("收起键盘"), "keyboard.chevron.compact.down") { $0.dismissKeyboard() }
                if collapsed {
                    primary.set([], leading: toggle, trailing: hide)
                } else {
                    var tools = traits
                    if !field.clipboard { tools.preferences.toolbar.removeAll { ["clipboard", "phrases"].contains($0) } }
                    primary.tools(tools, leading: toggle, trailing: hide) { [weak self] id in self?.tool(id) }
                }
            }
        case .picker(let kind):
            picker.isHidden = false
            let kinds: [PickerKind] = [.symbols, .emoji, .faces]
            var items = kinds.map { item in
                let tool = KeyboardTool(item.rawValue)
                let choice = button(tool.name) { $0.show(.picker(item)) }
                if kind == item {
                    choice.tintColor = .systemBlue
                    choice.accessibilityTraits.insert(.selected)
                }
                return choice
            }
            items.append(button(keyboardString("搜索表情"), "magnifyingglass") { $0.show(.search) })
            primary.set(items, leading: globe(), trailing: backButton(), distribute: true)
        case .search: searchBar(input)
        case .expanded: expanded(input)
        case .options:
            let buttons = traits.preferences.options.map { name in
                let item = button(name, nil) { owner in
                    guard let session = owner.host else { return }
                    session.setOption(name, enabled: !session.option(name))
                    owner.refresh()
                }
                if input.option(name) {
                    item.accessibilityTraits.insert(.selected)
                    item.setImage(UIImage(systemName: "checkmark"), for: .normal)
                }
                return item
            }
            list(keyboardString("方案开关"), buttons: buttons)
        case .schemes:
            var buttons = orderedSchemas(input).map { id in
                let item = button(input.schemas[id] ?? id) { owner in
                    owner.overrideField = nil
                    owner.host?.switchSchema(id)
                    owner.show(.keyboard)
                }
                if input.schemaID == id && !input.isEnglish {
                    item.accessibilityTraits.insert(.selected)
                    item.setImage(UIImage(systemName: "checkmark"), for: .normal)
                }
                return item
            }
            let english = button(keyboardString("英文直输")) { owner in
                if owner.host?.isEnglish == false { owner.host?.toggleEnglish() }
                owner.show(.keyboard)
            }
            if input.isEnglish { english.setImage(UIImage(systemName: "checkmark"), for: .normal) }
            buttons.append(english)
            list(keyboardString("输入方案"), buttons: buttons)
        case .clips(let phrases): clips(phrases)
        case .parts: parts()
        case .notice: list(message, buttons: [])
        }
        secondary.isHidden = !hasSecondBar
        view.setNeedsLayout()
    }

    private func tool(_ id: String) {
        guard validate() else { return }
        feedback()
        switch id {
        case "schemas": show(.schemes)
        case "options": show(.options)
        case "clipboard", "phrases": show(.clips(id == "phrases"))
        case "split":
            traits.preferences.split.toggle()
            refresh()
        default:
            if let kind = PickerKind(rawValue: id) { show(.picker(kind)) }
        }
    }

    private func list(_ title: String, buttons: [UIButton]) {
        panel.isHidden = false
        let head = keyboardButton(title) {}
        head.isUserInteractionEnabled = false
        head.accessibilityTraits = .header
        primary.set([head], leading: globe(), trailing: backButton())
        panel.set(buttons.map { [$0] }, fullWidth: true)
    }

    private func preeditBar(_ session: InputSession) {
        hasSecondBar = true
        let left = button(keyboardString("左移"), "chevron.left") { $0.move(-1) }
        let right = button(keyboardString("右移"), "chevron.right") { $0.move(1) }
        let cancel = button(keyboardString("取消组字"), "xmark.circle") { $0.host?.reset() }
        let edit = button(session.preedit) { owner in
            guard let session = owner.host else { return }
            session.moveCaret(to: session.caret == 0 ? session.rawInput.utf8.count : 0)
        }
        edit.accessibilityHint = keyboardString("切换到输入串开头或末尾")
        var items = [edit]
        if session.caret < session.rawInput.utf8.count {
            let bytes = session.rawInput.utf8
            let before = String(decoding: bytes.prefix(session.caret), as: UTF8.self)
            let after = String(decoding: bytes.dropFirst(session.caret), as: UTF8.self)
            let code = keyboardButton(before + "│" + after) {}
            code.isUserInteractionEnabled = false
            items.append(code)
        }
        items.append(right)
        primary.set(items, leading: left, trailing: cancel)
    }

    private func choice(_ word: Candidate, session: InputSession) -> UIButton {
        candidateButton(word, tracking: { [weak self, weak session] active in
            self?.isTrackingCandidate = active
            session?.setTracking(active)
        }, select: { [weak self, weak session] index in
            guard let self, validate(), let session, session === input, session.candidates.contains(word) else { return }
            feedback()
            isTrackingCandidate = false
            session.select(index)
            if page == .expanded { show(.keyboard) }
        })
    }

    private func candidates(_ session: InputSession, in bar: KeyboardBar) {
        guard !isTrackingCandidate else { return }
        let more = button(keyboardString("展开候选"), "chevron.down") { $0.show(.expanded) }
        let items = session.candidates.map { choice($0, session: session) }
        bar.set(items, trailing: more)
    }

    private func expanded(_ session: InputSession) {
        hasSecondBar = true
        panel.isHidden = false
        let labels = [keyboardString("全部"), keyboardString("单字"), keyboardString("部首"),
                      keyboardString("笔画"), keyboardString("表情")]
        let modes = CandidateFilter.allCases.map { mode in
            let item = button(labels[mode.rawValue]) { owner in owner.filter = mode; owner.refresh() }
            if mode == filter { item.tintColor = .systemBlue; item.accessibilityTraits.insert(.selected) }
            return item
        }
        primary.set(modes, leading: globe(), trailing: backButton(), distribute: true)
        let prev = button(keyboardString("上一页"), "chevron.left") { $0.host?.changePage(backward: true) }
        let next = button(keyboardString("下一页"), "chevron.right") { $0.host?.changePage(backward: false) }
        prev.isEnabled = session.page > 0
        next.isEnabled = !session.isLastPage
        var strokes = HanIndex.strokes.map { stroke in
            button(String(stroke)) { owner in
                guard owner.prefix.count < 64 else { return }
                owner.prefix.append(stroke)
                owner.refresh()
            }
        }
        if !prefix.isEmpty {
            strokes.insert(button(prefix) { owner in owner.prefix = ""; owner.refresh() }, at: 0)
            strokes.append(button(keyboardString("撤销笔画"), "delete.backward") { owner in
                if !owner.prefix.isEmpty { owner.prefix.removeLast() }
                owner.refresh()
            })
        }
        secondary.set(strokes, leading: prev, trailing: next)
        let groups = HanIndex.bundled?.filter(session.candidates, mode: filter, prefix: prefix)
            ?? [CandidateGroup(words: session.candidates)]
        panel.set(groups.map { group in
            var buttons = group.words.map { choice($0, session: session) }
            if let heading = group.heading {
                let title = keyboardButton(heading) {}
                title.isUserInteractionEnabled = false
                title.tintColor = .secondaryLabel
                title.accessibilityTraits = .header
                buttons.insert(title, at: 0)
            }
            return buttons
        })
    }

    private func startSearch() {
        guard let host else { return }
        let session = host.makeSearchSession()
        if !host.schemaID.isEmpty && session.schemaID != host.schemaID { session.switchSchema(host.schemaID) }
        if session.isEnglish != host.isEnglish { session.toggleEnglish() }
        search = session
        session.onChange = { [weak self] in self?.refresh() }
        session.onCommit = { [weak self] text in
            if let self { query = String((query + text).suffix(64)) }
            return false
        }
        let defaults = KeyboardStorage.defaults
        let language = (defaults.dictionary(forKey: "schemaLanguages")?[host.schemaID] as? String)
            ?? (host.isEnglish ? "en" : "zh-Hans")
        searchTask = Task { [weak self] in
            let loaded = await Task.detached(priority: .userInitiated) {
                let index = EmojiKeywords.load(language: language)
                guard let catalog = KeyboardCatalog.bundled else { return (index, [String](), [String: String]()) }
                let release = EmojiRelease.installed(in: catalog)
                return (index, (release?.groups ?? catalog.emoji).flatMap(\.items), release?.names ?? [:])
            }.value
            guard !Task.isCancelled, let self, self.search === session else { return }
            (keywords, emoji, emojiNames) = loaded
            refresh()
        }
    }

    private func stopSearch() {
        searchTask?.cancel()
        searchTask = nil
        search?.onChange = nil
        search?.onCommit = nil
        search?.reset()
        search = nil
        query = ""
        keywords = nil
        emoji = []
        emojiNames = [:]
    }

    private func searchBar(_ session: InputSession) {
        hasSecondBar = true
        let code = query + session.rawInput
        let title = button(code.isEmpty ? keyboardString("搜索表情") : code) { owner in
            owner.query = ""
            owner.search?.reset()
        }
        var matches = [String]()
        var seen = Set<String>()
        if let keywords {
            let terms = session.candidates.prefix(4).map { query + $0.text } + [code]
            for term in terms where !term.isEmpty {
                for value in keywords.search(term, catalog: emoji, names: emojiNames) where seen.insert(value).inserted {
                    matches.append(value)
                }
            }
        }
        let results = matches.prefix(80).map { value in
            let glyph = EmojiRelease.tinted(value, tone: traits.preferences.tone)
            return button(glyph) { owner in
                owner.show(.keyboard)
                owner.host?.insert(glyph)
            }
        }
        primary.set([title] + session.candidates.map { choice($0, session: session) }, trailing: backButton())
        secondary.set(results)
    }

    private var clipStore: ClipStore { ClipStore(root: KeyboardStorage.sharedRoot, writable: hasFullAccess) }

    private func clipboardAction(_ action: KeyStroke) {
        guard field?.clipboard == true, search == nil else { return }
        guard hasFullAccess else {
            message = keyboardString("剪贴板需要完全访问")
            show(.notice)
            return
        }
        if action == .copy {
            guard let text = textDocumentProxy.selectedText, !text.isEmpty else { return }
            UIPasteboard.general.string = text
        } else if let text = UIPasteboard.general.string, !text.isEmpty {
            host?.insert(text)
            _ = try? clipStore.add(text)
        }
    }

    private func clips(_ phrases: Bool) {
        guard field?.clipboard == true else { return }
        do {
            var buttons = try clipStore.entries(phrases: phrases).map { clip in
                let item = button(clip.masked) { $0.host?.insert(clip.text); $0.show(.keyboard) }
                item.titleLabel?.lineBreakMode = .byTruncatingTail
                if clip.pinned { item.setImage(UIImage(systemName: "pin.fill"), for: .normal) }
                var actions = [UIAction]()
                if !clip.sensitive {
                    actions.append(UIAction(title: keyboardString("分词")) { [weak self] _ in
                        guard let self, validate() else { return }
                        selectedClip = clip
                        selectedTokens.removeAll()
                        show(.parts)
                    })
                }
                if hasFullAccess {
                    actions.append(UIAction(title: clip.pinned ? keyboardString("取消置顶") : keyboardString("置顶")) { [weak self] _ in
                        self?.editClips { try $0.setPinned(!clip.pinned, for: clip) }
                    })
                    if !clip.sensitive && !phrases {
                        actions.append(UIAction(title: keyboardString("保存为常用语")) { [weak self] _ in
                            self?.editClips { try $0.savePhrase(clip) }
                        })
                    }
                }
                if !actions.isEmpty { item.menu = UIMenu(children: actions) }
                return item
            }
            if !phrases {
                buttons.insert(button(keyboardString("粘贴")) { owner in
                    owner.show(.keyboard)
                    owner.dispatch(.paste)
                }, at: 0)
            }
            list(phrases ? keyboardString("常用语") : keyboardString("剪贴板"), buttons: buttons)
        } catch { list(keyboardString("无法读取剪贴板记录"), buttons: []) }
    }

    private func editClips(_ edit: (ClipStore) throws -> Void) {
        guard validate(), field?.clipboard == true, hasFullAccess else { return }
        do { try edit(clipStore); refresh() }
        catch {
            message = keyboardString("记录已变更，请重新打开")
            show(.notice)
        }
    }

    private func parts() {
        guard let clip = selectedClip, !clip.sensitive else { return }
        panel.isHidden = false
        let submit = button(keyboardString("插入")) { owner in
            let text = clip.joined(owner.selectedTokens)
            owner.host?.insert(text)
            owner.show(.keyboard)
        }
        submit.isEnabled = !selectedTokens.isEmpty
        primary.set([submit], leading: globe(), trailing: backButton())
        panel.set([clip.tokens.enumerated().map { i, text in
            let item = button(text) { owner in
                if owner.selectedTokens.contains(i) { owner.selectedTokens.remove(i) } else { owner.selectedTokens.insert(i) }
                owner.refresh()
            }
            if selectedTokens.contains(i) {
                item.accessibilityTraits.insert(.selected)
                item.backgroundColor = .tertiarySystemFill
            }
            return item
        }], reset: false)
    }
}
