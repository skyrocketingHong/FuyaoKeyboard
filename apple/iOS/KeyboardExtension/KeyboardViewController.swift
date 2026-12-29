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

    @MainActor var title: String {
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

    private struct ToolbarState: Equatable {
        let collapsed: Bool
        let wide: Bool
        let split: Bool
        let clipboard: Bool
    }

    private var toolbarState: ToolbarState?
    private var dispatchingKey = false
    private let keys = KeyboardSurface()
    private var picker: PickerPanel?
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
    private var markedCaret = 0
    private var editingProxy = false
    private var deletionTask: Task<Void, Never>?
    private var filter = CandidateFilter.all
    private var prefix = ""
    private var query = ""
    private var searchResults: EmojiSearchStrip?
    private var clipboard: ClipboardPanel?
    private var clipboardLoad: Task<Void, Never>?
    private var message = ""
    private var hasSecondBar = false
    private var collapsed = false
    private var isTrackingCandidate = false
    private lazy var haptics = UISelectionFeedbackGenerator(view: view)

    override func loadView() {
        let root = KeyboardInputView(frame: .zero, inputViewStyle: .keyboard)
        root.allowsSelfSizing = true
        let background = KeyboardBackdrop(previewing: false)
        background.frame = root.bounds
        background.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        root.addSubview(background)
        inputView = root
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        hasDictationKey = false
        height = view.heightAnchor.constraint(equalToConstant: 260)
        height.priority = UILayoutPriority(999)
        height.isActive = true
        view.clipsToBounds = true
        for child in [keys, panel, primary, secondary] { view.addSubview(child) }
        keys.installGlobe = { [weak self] button in self?.installGlobe(button) }
        keys.action = { [weak self] action in self?.dispatch(action) }
        keys.cursor = { [weak self] amount in self?.move(amount) }
        keys.feedback = { [weak self] in self?.feedback() }
        keys.tracking = { [weak self] value in
            if value { self?.stopDeletion() }
            self?.input?.setTracking(value)
        }
        keys.prepareDeletion = { [weak self] unit in self?.prepareDeletion(unit) }
        keys.deletionTick = { [weak self] in
            guard let self, traits.preferences.haptics else { return }
            haptics.selectionChanged()
        }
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
        stopDeletion()
        keys.cancelSwipe()
        if page == .search || picker != nil || clipboard != nil || clipboardLoad != nil { show(.keyboard) }
        if let host { host.memoryWarning() }
        else {
            keys.releaseInactiveLayout()
            Task { await ModelStore.shared.unload() }
        }
    }

    private func beginField() {
        endField()
        let next = Field(textDocumentProxy, fullAccess: hasFullAccess)
        field = next
        traits.interfaceLanguage = .current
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
            if !self.marked.isEmpty {
                let end = String.Index(utf16Offset: self.markedCaret, in: self.marked)
                let prefix = self.marked[..<end]
                if text.hasSuffix(prefix) { text.removeLast(prefix.count) }
            }
            return String(text.suffix(128))
        }
        session.onCommit = { [weak self] text in self?.commit(text, to: next) ?? false }
        session.onChange = { [weak self] in self?.sessionChanged() }
        setAppearance()
        autocapitalize()
        refresh()
    }

    private func endField() {
        stopDeletion()
        host?.onChange = nil
        host?.onCommit = nil
        host?.context = nil
        clearMark()
        stopSearch()
        keys.cancelTouches()
        closePicker()
        host?.reset()
        host = nil
        field = nil
        page = .keyboard
        closeClipboard()
        toolbarState = nil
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
        if !editingProxy { keys.cancelSwipe() }
        guard !editingProxy, validate() else { return }
        setAppearance()
        autocapitalize()
        refresh()
    }

    override func selectionDidChange(_ textInput: UITextInput?) {
        super.selectionDidChange(textInput)
        if !editingProxy { keys.cancelSwipe() }
        guard !editingProxy, validate() else { return }
        // Host selection changes invalidate the old composition and all pending predictions.
        if !marked.isEmpty {
            editingProxy = true
            textDocumentProxy.unmarkText()
            marked = ""
            markedCaret = 0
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
        markedCaret = 0
        guard target.mayReadContext, matches(target),
              let after = textDocumentProxy.documentContextBeforeInput else { return false }
        return before != after && after.hasSuffix(text)
    }

    private func clearMark() {
        guard !marked.isEmpty else { return }
        defer { marked = ""; markedCaret = 0 }
        guard field?.document == textDocumentProxy.documentIdentifier else { return }
        editingProxy = true
        textDocumentProxy.setMarkedText("", selectedRange: NSRange(location: 0, length: 0))
        textDocumentProxy.unmarkText()
        editingProxy = false
    }

    private func updateMarkedText() {
        guard let field, let host, traits.preferences.inlinePreedit, field.mayReadContext,
              matches(field), !editingProxy, host.preedit != marked || host.markedSelection.location != markedCaret else { return }
        guard !host.preedit.isEmpty else { clearMark(); return }
        editingProxy = true
        marked = host.preedit
        markedCaret = host.markedSelection.location
        textDocumentProxy.setMarkedText(marked, selectedRange: host.markedSelection)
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
        let numeric = input.conversionText == nil && (id == "t9" || id.hasSuffix("_t9") || name.contains("九键"))
        let base = search == nil ? field.kind : KeyField.text
        traits.field = overrideField ?? (numeric && !input.isEnglish && base == .text ? .numbers : base)
        traits.english = input.isEnglish || input.conversionText != nil
        traits.globe = needsInputModeSwitchKey
        keys.configure(traits)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        let area = view.safeAreaLayoutGuide.layoutFrame
        let metrics = KeyboardMetrics(width: area.width, pad: traitCollection.userInterfaceIdiom == .pad,
                                      compactHeight: traitCollection.verticalSizeClass == .compact,
                                      split: traits.preferences.split, secondBar: hasSecondBar)
        if traits.wide != metrics.wide || traits.landscape != metrics.landscape || traits.globe != needsInputModeSwitchKey {
            traits.wide = metrics.wide
            traits.landscape = metrics.landscape
            traits.globe = needsInputModeSwitchKey
            refresh()
            if case .picker(let kind) = page { openPicker(kind) }
        }
        let bar = metrics.bar
        let extra = metrics.secondary
        let requested = metrics.height + view.safeAreaInsets.top + view.safeAreaInsets.bottom
        if height.constant != requested { height.constant = requested }
        primary.frame = CGRect(x: area.minX, y: area.minY, width: area.width, height: bar)
        secondary.frame = CGRect(x: area.minX, y: area.minY + bar, width: area.width, height: extra)
        searchResults?.frame = secondary.frame
        let frame = CGRect(x: area.minX, y: area.minY + bar + extra, width: area.width, height: max(0, area.height - bar - extra))
        keys.popupTopInset = bar + extra
        keys.frame = frame
        panel.frame = frame
        clipboard?.frame = frame
        picker?.frame = frame
    }

    private func feedback() {
        if traits.preferences.sound { UIDevice.current.playInputClick() }
        if traits.preferences.haptics { haptics.selectionChanged() }
    }

    private func move(_ amount: Int) {
        guard validate(), let input, input.conversionText == nil else { return }
        if !input.preedit.isEmpty {
            for _ in 0..<abs(amount) { _ = input.key(amount < 0 ? 0xff51 : 0xff53) }
        } else if search == nil {
            textDocumentProxy.adjustTextPosition(byCharacterOffset: amount)
        }
    }

    private func sessionChanged() {
        if !dispatchingKey { refresh() }
    }

    private func stopDeletion() {
        deletionTask?.cancel()
        deletionTask = nil
    }

    private func snapshot(for target: Field, session: InputSession) -> SwipeDeleteRange.Snapshot? {
        guard target.mayReadContext, page == .keyboard, host === session, matches(target),
              !editingProxy, session.preedit.isEmpty, session.rawInput.isEmpty,
              marked.isEmpty, session.conversionText == nil else { return nil }
        let proxy = textDocumentProxy
        guard proxy.selectedText?.isEmpty != false else { return nil }
        return .init(document: proxy.documentIdentifier, before: proxy.documentContextBeforeInput,
                     after: proxy.documentContextAfterInput)
    }

    private func prepareDeletion(_ unit: SwipeDeleteRange.Unit) -> KeyboardDeletion? {
        guard let target = field, let session = input, matches(target), !isTrackingCandidate,
              page == .keyboard || page == .search else { return nil }
        if let draft = session.conversionText {
            return KeyboardDeletion(local: draft, unit: unit) { [weak self, weak session] remaining in
                guard let self, let session, session === input, matches(target),
                      session.conversionText == draft else { return }
                session.editConversion(remaining)
            }
        }
        if !session.preedit.isEmpty || !session.rawInput.isEmpty {
            let raw = session.rawInput
            let spelling = session.preedit
            return KeyboardDeletion(local: spelling.isEmpty ? raw : spelling, unit: .composition) { [weak self, weak session] _ in
                guard let self, let session, session === input, matches(target),
                      session.rawInput == raw, session.preedit == spelling else { return }
                session.reset()
            }
        }
        if page == .search {
            let original = query
            return KeyboardDeletion(local: original, unit: unit) { [weak self, weak session] remaining in
                guard let self, let session, session === search, matches(target), query == original,
                      session.rawInput.isEmpty else { return }
                query = remaining
                session.reset()
            }
        }
        guard let captured = snapshot(for: target, session: session),
              let range = SwipeDeleteRange(captured, unit: unit) else { return nil }
        return KeyboardDeletion(range: range) { [weak self, weak session] steps in
            guard let self, let session else { return }
            stopDeletion()
            deletionTask = Task { [weak self, weak session] in
                guard let self, let session else { return }
                var sent = false
                await range.commit(steps: steps) {
                    self.snapshot(for: target, session: session)
                } deleteBackward: {
                    if !sent {
                        // Discard predictions only after the document has passed validation.
                        sent = true
                        self.dispatchingKey = true
                        session.reset()
                        self.dispatchingKey = false
                    }
                    self.editingProxy = true
                    self.textDocumentProxy.deleteBackward()
                    self.editingProxy = false
                }
                guard !Task.isCancelled else { return }
                deletionTask = nil
                guard sent, session === host, matches(target) else { return }
                autocapitalize()
                refresh()
            }
        }
    }

    private func dispatch(_ action: KeyStroke) {
        stopDeletion()
        guard validate(), let session = input else { return }
        // A key can reset composition, commit and change Shift in one pass.
        // Paint the final state once. Async candidates update independently.
        dispatchingKey = true
        defer { dispatchingKey = false }
        if let draft = session.conversionText {
            switch action {
            case .key(let text), .literal(let text):
                session.editConversion(draft + text)
                if traits.shift == .once { traits.shift = .off }
            case .space: session.editConversion(draft + " ")
            case .delete: session.editConversion(String(draft.dropLast()))
            case .numbers: overrideField = .numbers
            case .letters: overrideField = .text
            case .shift: traits.shift = traits.shift == .off ? .once : .off
            case .lock: traits.shift = .locked
            case .language, .schemes, .nextSchema: session.endConversion()
            case .globe: advanceToNextInputMode()
            case .symbols, .emoji:
                show(.picker(action == .symbols ? .symbols : .emoji))
                return
            case .enter, .submit, .second, .tab, .copy, .paste: break
            }
            refresh()
            return
        }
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
            if let word = session.candidates.filter({ !$0.isConversion }).dropFirst().first { session.select(word.index) }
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
        let installed = session.schemas
        return saved.filter { installed[$0] != nil } + installed.keys.filter { !saved.contains($0) }.sorted()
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
        stopDeletion()
        if page == .search && next != .search { stopSearch() }
        if case .picker = page { closePicker() }
        let previous = page
        closeClipboard()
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
        if case .clips(let phrases) = next { loadClipboard(phrases: phrases) }
        refresh()
        if next != previous {
            if !panel.isHidden { KeyboardAppearance.reveal(panel) }
            else if let picker { KeyboardAppearance.reveal(picker) }
            else { KeyboardAppearance.reveal(primary) }
        }
    }

    private func openPicker(_ kind: PickerKind) {
        let picker = picker ?? PickerPanel()
        if self.picker == nil {
            self.picker = picker
            view.insertSubview(picker, belowSubview: primary)
            picker.back = { [weak self] in self?.show(.keyboard) }
            picker.delete = { [weak self] in self?.dispatch(.delete) }
            picker.flick = { [weak self] action in self?.dispatch(action) }
            picker.select = { [weak self] value in
                self?.dispatch(.literal(value))
                if self?.input?.conversionText != nil { self?.show(.keyboard) }
            }
        }
        picker.open(kind, traits: traits, remember: field?.mayReadContext == true)
    }

    private func closePicker() {
        picker?.close()
        picker?.removeFromSuperview()
        picker = nil
    }

    private func refresh() {
        guard let input, let field, matches(field) else { return }
        setTraits()
        updateMarkedText()
        if page == .expanded && input.preedit.isEmpty && input.candidates.isEmpty { page = .keyboard }
        keys.isHidden = page != .keyboard && page != .search
        if !keys.isHidden && view.subviews.last !== keys { view.bringSubviewToFront(keys) }
        if page != .keyboard || !input.preedit.isEmpty || !input.candidates.isEmpty { toolbarState = nil }
        let panelWasVisible = !panel.isHidden
        panel.isHidden = true
        hasSecondBar = false
        switch page {
        case .keyboard:
            if let draft = input.conversionText {
                toolbarState = nil
                conversionBar(input, draft: draft)
            } else if !input.preedit.isEmpty {
                preeditBar(input)
                candidates(input, in: secondary)
            } else if !input.candidates.isEmpty {
                candidates(input, in: primary)
            } else {
                let next = ToolbarState(collapsed: collapsed, wide: traits.wide,
                                        split: traits.preferences.split, clipboard: field.clipboard)
                guard toolbarState != next else { break }
                toolbarState = next
                let toggle = button(collapsed ? keyboardString("展开工具") : keyboardString("收起工具"),
                                    collapsed ? "chevron.right" : "chevron.left") { controller in
                    controller.collapsed.toggle()
                    controller.refresh()
                    KeyboardAppearance.reveal(controller.primary)
                }
                let hide = button(keyboardString("收起键盘"), "keyboard.chevron.compact.down") { $0.dismissKeyboard() }
                if collapsed {
                    primary.set([], leading: toggle, trailing: hide)
                } else {
                    var tools = traits
                    if !field.clipboard { tools.preferences.toolbar.removeAll { ["clipboard", "phrases"].contains($0) } }
                    if !input.canConvert { tools.preferences.toolbar.removeAll { $0 == "convert" } }
                    primary.tools(tools, leading: toggle, trailing: hide) { [weak self] id in self?.tool(id) }
                }
            }
        case .picker(let kind):
            let kinds: [PickerKind] = [.symbols, .emoji, .faces]
            let search = input.conversionText == nil ? button(keyboardString("搜索表情"), "magnifyingglass") { $0.show(.search) } : nil
            primary.modes(kinds.map { KeyboardTool($0.rawValue).name }, label: keyboardString("符号与表情"),
                          selected: kinds.firstIndex(of: kind) ?? 0, leading: globe(), trailing: backButton(),
                          accessory: search) { [weak self] index in
                guard let self, case .picker = page, kinds.indices.contains(index), validate() else { return }
                feedback()
                show(.picker(kinds[index]))
            }
        case .search: searchBar(input)
        case .expanded: expanded(input)
        case .options:
            let buttons = traits.preferences.options.map { name in
                let item = button(SchemaOptions.title(name)) { owner in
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
            let installed = input.schemas
            var buttons = orderedSchemas(input).map { id in
                let item = button(installed[id] ?? id) { owner in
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
        case .clips(let phrases): clipboardBar(phrases: phrases)
        case .parts: selectionBar()
        case .notice: list(message, buttons: [])
        }
        if panelWasVisible && panel.isHidden { panel.set([]) }
        let hideSecondary = !hasSecondBar || page == .search
        if hideSecondary && !secondary.isHidden { secondary.set([]) }
        secondary.isHidden = hideSecondary
        view.setNeedsLayout()
    }

    private func tool(_ id: String) {
        guard validate() else { return }
        feedback()
        switch id {
        case "convert": startConversion()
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

    private func startConversion() {
        guard let field, field.mayReadContext, matches(field), let host, host.canConvert else { return }
        let composing = !host.rawInput.isEmpty
        let selected = composing ? nil : textDocumentProxy.selectedText
        host.beginConversion(selection: selected) { [weak self] in
            guard let self, matches(field) else { return false }
            return composing || textDocumentProxy.selectedText == selected
        }
    }

    private func conversionBar(_ session: InputSession, draft: String) {
        hasSecondBar = true
        let title = keyboardButton(draft.isEmpty ? keyboardString("输入文字、数字或算式") : draft) {}
        title.isUserInteractionEnabled = false
        title.accessibilityTraits = .header
        let close = button(keyboardString("返回键盘"), "xmark.circle") { $0.host?.endConversion() }
        let clear = button(keyboardString("清空转换内容"), "delete.left") { $0.host?.editConversion("") }
        var controls = [title, clear]
        for (label, text) in [(keyboardString("日期"), "今天"), (keyboardString("时间戳"), "时间戳"),
                              ("UUID", "uuid"), ("U+", "U+"), ("0x", "0x")] {
            controls.append(button(label) { $0.host?.editConversion(text) })
        }
        for symbol in ["(", ")", "+", "-", "*", "/", "%"] {
            controls.append(button(symbol) { $0.host?.editConversion(draft + symbol) })
        }
        primary.set(controls, leading: globe(), trailing: close)
        if !isTrackingCandidate { secondary.set(session.candidates.map { choice($0, session: session) }) }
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
        if session.canConvert {
            items.append(button(keyboardString("转换工具"), "arrow.triangle.2.circlepath") { $0.startConversion() })
        }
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
        let modes = CandidateFilter.allCases
        primary.modes(modes.map { keyboardString($0.title) }, label: keyboardString("筛选候选"),
                      selected: filter.rawValue, leading: globe(), trailing: backButton()) { [weak self] index in
            guard let self, page == .expanded, modes.indices.contains(index), validate() else { return }
            feedback()
            filter = modes[index]
            refresh()
            KeyboardAppearance.reveal(panel)
        }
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
        guard !groups.isEmpty else {
            let reset = button(keyboardString("显示全部候选")) { owner in
                owner.prefix = ""
                owner.filter = .all
                owner.refresh()
            }
            panel.set([[reset]], fullWidth: true)
            return
        }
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
        session.onChange = { [weak self] in self?.sessionChanged() }
        session.onCommit = { [weak self] text in
            if let self { query = String((query + text).suffix(64)) }
            return false
        }
        let defaults = KeyboardStorage.defaults
        let language = (defaults.dictionary(forKey: "schemaLanguages")?[host.schemaID] as? String)
            ?? (host.isEnglish ? "en" : "zh-Hans")
        let results = EmojiSearchStrip(language: language, tone: traits.preferences.tone)
        results.select = { [weak self, weak session] value in
            guard let self, let session, session === search, validate() else { return }
            feedback()
            show(.keyboard)
            self.host?.insert(value)
        }
        searchResults = results
        view.addSubview(results)
    }

    private func stopSearch() {
        searchResults?.close()
        searchResults?.removeFromSuperview()
        searchResults = nil
        search?.onChange = nil
        search?.onCommit = nil
        search?.reset()
        search = nil
        query = ""
    }

    private func searchBar(_ session: InputSession) {
        hasSecondBar = true
        let code = query + session.rawInput
        let title = button(code.isEmpty ? keyboardString("搜索表情") : code) { owner in
            owner.query = ""
            owner.search?.reset()
        }
        let terms = session.candidates.prefix(4).map { query + $0.text } + [code]
        searchResults?.update(terms.filter { !$0.isEmpty })
        primary.set([title] + session.candidates.map { choice($0, session: session) }, trailing: backButton())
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

    private func selectionBar() {
        let submit = button(keyboardString("插入")) { $0.clipboard?.insertSelection() }
        submit.isEnabled = clipboard?.hasSelection == true
        clipboard?.selectionChanged = { [weak submit] enabled in submit?.isEnabled = enabled }
        primary.set([submit], leading: globe(), trailing: backButton())
        guard let clipboard, clipboard.pageCount > 1 else { return }
        hasSecondBar = true
        let page = clipboard.wordPage
        let count = clipboard.pageCount
        let previous = button(keyboardString("上一页"), "chevron.left") { $0.goToWordPage(page - 1) }
        let next = button(keyboardString("下一页"), "chevron.right") { $0.goToWordPage(page + 1) }
        previous.isEnabled = page > 0
        next.isEnabled = page + 1 < count
        let position = keyboardButton(keyboardString("\(page + 1) / \(count)")) {}
        position.accessibilityLabel = keyboardString("第 \(page + 1) 页，共 \(count) 页")
        position.showsMenuAsPrimaryAction = true
        position.menu = UIMenu(children: [
            UIAction(title: keyboardString("第一页")) { [weak self, weak clipboard] _ in
                guard let self, let clipboard, self.clipboard === clipboard else { return }
                goToWordPage(0)
            },
            UIAction(title: keyboardString("最后一页")) { [weak self, weak clipboard] _ in
                guard let self, let clipboard, self.clipboard === clipboard else { return }
                goToWordPage(count - 1)
            }
        ])
        secondary.set([position], leading: previous, trailing: next, distribute: true)
    }

    private func goToWordPage(_ number: Int) {
        guard page == .parts, validate(), field?.clipboard == true else { return }
        clipboard?.changePage(to: number)
        refresh()
    }

    private func clipboardBar(phrases: Bool) {
        let head = keyboardButton(phrases ? keyboardString("常用语") : keyboardString("剪贴板")) {}
        head.isUserInteractionEnabled = false
        head.accessibilityTraits = .header
        var items = [head]
        if !phrases {
            items.append(button(keyboardString("粘贴"), "doc.on.clipboard") { owner in
                owner.show(.keyboard)
                owner.dispatch(.paste)
            })
        }
        primary.set(items, leading: globe(), trailing: backButton())
    }

    private func closeClipboard() {
        clipboardLoad?.cancel()
        clipboardLoad = nil
        clipboard?.removeFromSuperview()
        clipboard = nil
    }

    private func loadClipboard(phrases: Bool, split: ClipEntry? = nil) {
        guard field?.clipboard == true else { return }
        let store = clipStore
        clipboardLoad?.cancel()
        clipboardLoad = Task { [weak self] in
            do {
                let content = try await ClipboardPanel.Content.load(store: store, phrases: phrases, split: split)
                guard !Task.isCancelled, let self, validate(), field?.clipboard == true else { return }
                let list = ClipboardPanel(content: content)
                list.menu = { [weak self, weak list] entry in
                    guard let self, let list, clipboard === list else { return nil }
                    return clipMenu(entry, in: list)
                }
                list.insert = { [weak self, weak list] text in
                    guard let self, let list, clipboard === list, validate(), field?.clipboard == true else { return }
                    if page != .parts { feedback() }
                    show(.keyboard)
                    host?.insert(text)
                }
                let offset = clipboard?.contentOffset ?? .zero
                clipboard?.removeFromSuperview()
                clipboard = list
                view.insertSubview(list, belowSubview: primary)
                list.frame = panel.frame
                list.contentOffset = offset
                KeyboardAppearance.reveal(list)
                clipboardLoad = nil
                refresh()
            } catch {
                guard !Task.isCancelled, let self, validate() else { return }
                message = keyboardString("无法读取剪贴板记录")
                show(.notice)
            }
        }
    }

    private func clipMenu(_ clip: ClipEntry, in list: ClipboardPanel) -> UIMenu? {
        var actions = [UIAction]()
        if !clip.sensitive {
            actions.append(UIAction(title: keyboardString("分词"), image: UIImage(systemName: "text.word.spacing")) {
                [weak self, weak list] _ in
                guard let self, let list, clipboard === list, validate(), field?.clipboard == true else { return }
                show(.parts)
                loadClipboard(phrases: clip.phrase, split: clip)
            })
        }
        if hasFullAccess {
            let pin = clip.pinned ? keyboardString("取消置顶") : keyboardString("置顶")
            actions.append(UIAction(title: pin, image: UIImage(systemName: clip.pinned ? "pin.slash" : "pin")) {
                [weak self, weak list] _ in
                guard let self, let list, clipboard === list else { return }
                editClips { try $0.setPinned(!clip.pinned, for: clip) }
            })
            if !clip.sensitive && !clip.phrase {
                actions.append(UIAction(title: keyboardString("保存为常用语"), image: UIImage(systemName: "text.quote")) {
                    [weak self, weak list] _ in
                    guard let self, let list, clipboard === list else { return }
                    editClips { try $0.savePhrase(clip) }
                })
            }
        }
        return actions.isEmpty ? nil : UIMenu(children: actions)
    }

    private func editClips(_ edit: (ClipStore) throws -> Void) {
        guard validate(), field?.clipboard == true, hasFullAccess, case .clips(let phrases) = page else { return }
        do { try edit(clipStore); loadClipboard(phrases: phrases) }
        catch {
            message = keyboardString("记录已变更，请重新打开")
            show(.notice)
        }
    }
}
