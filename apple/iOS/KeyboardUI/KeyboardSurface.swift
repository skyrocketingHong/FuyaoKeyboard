// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import UIKit

enum ShiftState { case off, once, locked }

@MainActor
struct KeyTraits: Equatable {
    var interfaceLanguage = InterfaceLanguage.current
    var field: KeyField = .text
    var wide = false
    var landscape = false
    var globe = false
    var english = false
    var shift: ShiftState = .off
    var returnTitle = keyboardString("换行")
    var literalReturn = true
    var preferences = LayoutPreferences()
}

extension KeyStroke {
    @MainActor func label(_ traits: KeyTraits) -> String {
        switch self {
        case .key(let value): traits.shift == .off ? value : value.uppercased()
        case .literal(let value): value
        case .letters: keyboardString("ABC")
        case .numbers: keyboardString("123")
        case .symbols: keyboardString("#+=")
        case .emoji: keyboardString("表情")
        case .language, .nextSchema: traits.english ? keyboardString("英") : keyboardString("中")
        case .schemes: keyboardString("输入方案")
        case .space: keyboardString("空格")
        case .delete: keyboardString("删除")
        case .shift: keyboardString("大写")
        case .lock: keyboardString("锁定大写")
        case .tab: "⇥"
        case .enter: traits.returnTitle
        case .submit: "↵"
        case .second: keyboardString("第二候选")
        case .copy: keyboardString("复制")
        case .paste: keyboardString("粘贴")
        case .globe: keyboardString("切换键盘")
        }
    }

    @MainActor func spokenLabel(_ traits: KeyTraits) -> String {
        switch self {
        case .letters: keyboardString("字母键盘")
        case .numbers: keyboardString("数字键盘")
        case .symbols: keyboardString("符号键盘")
        case .language: traits.english ? keyboardString("切换到中文") : keyboardString("切换到英文")
        case .nextSchema: keyboardString("切换输入方案")
        case .shift where traits.shift == .locked: keyboardString("锁定大写")
        case .tab: keyboardString("制表符")
        case .submit: keyboardString("换行")
        default: label(traits)
        }
    }

    @MainActor func symbol(_ traits: KeyTraits) -> String? {
        switch self {
        case .shift: traits.shift == .locked ? "capslock.fill" : traits.shift == .once ? "shift.fill" : "shift"
        case .globe: "globe"
        case .emoji: "face.smiling"
        case .delete: "delete.backward"
        case .tab: "arrow.right.to.line"
        default: nil
        }
    }
}

/// Shared by the extension and the settings preview. Rendering never changes hit areas.
final class KeyboardSurface: UIView {
    var action: ((KeyStroke) -> Void)?
    var cursor: ((Int) -> Void)?
    var feedback: (() -> Void)?
    var prepareDeletion: ((SwipeDeleteRange.Unit) -> KeyboardDeletion?)?
    var deletionTick: (() -> Void)?
    var installGlobe: ((UIControl) -> Void)?
    var tracking: ((Bool) -> Void)?
    fileprivate private(set) var traits = KeyTraits()
    fileprivate private(set) lazy var appearance = KeyboardAppearance(traitCollection)
    var popupTopInset: CGFloat = 0
    private var layout: KeyboardLayout?
    private var rows = [[KeyButton]]()
    private var active = Set<ObjectIdentifier>()
    private let popup = ChoicePopup()
    private weak var owner: KeyButton?
    private var swipe: (key: KeyButton, deletion: KeyboardDeletion, ruler: SwipeDeleteRuler)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        isMultipleTouchEnabled = true
        semanticContentAttribute = .forceLeftToRight
        addSubview(popup)
        popup.dismiss()
        KeyboardAppearance.observe(self, change: #selector(updateAppearance(_:)))
    }
    required init?(coder: NSCoder) { fatalError() }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window == nil { cancelTouches() }
        updateAppearance(self)
    }

    @objc private func updateAppearance(_ sender: Any) {
        cancelSwipe()
        appearance = KeyboardAppearance(traitCollection)
        UIView.performWithoutAnimation {
            for key in rows.joined() { key.updateAppearance() }
            popup.updateAppearance(appearance)
        }
    }

    func configure(_ value: KeyTraits) {
        guard layout == nil || value != traits else { return }
        let next = KeyboardLayout(field: value.field, wide: value.wide, landscape: value.landscape,
                                  globe: value.globe, preferences: value.preferences)
        let rebuild = next.rows != layout?.rows
        let changePlane = layout != nil && value.field != traits.field
        traits = value
        if rebuild {
            releaseInactiveLayout()
            layout = next
            rows = next.rows.map { row in
                row.map { slot in
                    let button = KeyButton(slot: slot, surface: self)
                    insertSubview(button, belowSubview: popup)
                    if slot.action == .globe { installGlobe?(button) }
                    return button
                }
            }
        }
        for key in rows.joined() { key.update(value) }
        if changePlane && appearance.motion {
            for key in rows.joined() { key.setLegendOpacity(0.65) }
            UIView.animate(withDuration: 0.12, delay: 0, options: [.beginFromCurrentState, .allowUserInteraction, .curveEaseOut]) {
                for key in self.rows.joined() { key.setLegendOpacity(1) }
            }
        }
        setNeedsLayout()
    }

    func releaseInactiveLayout() {
        cancelTouches()
        for key in rows.joined() { key.removeFromSuperview() }
        rows = []
        layout = nil
    }

    func cancelTouches() {
        for key in rows.joined() { key.cancelTracking(with: nil) }
        owner = nil
        popup.dismiss()
    }

    func cancelSwipe() {
        swipe?.key.cancelTracking(with: nil)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        if let swipe, swipe.ruler.frame != bounds { cancelSwipe() }
        guard let layout, !rows.isEmpty else { return }
        let h = bounds.height / CGFloat(rows.count)
        let usable = bounds.width
        let (left, gap) = KeyboardMetrics.halves(width: usable, gapPercent: traits.preferences.splitGap,
                                                 biasPercent: traits.preferences.splitBias)
        for (index, row) in rows.enumerated() {
            for side in (layout.split ? [false, true] : [false]) {
                let keys = row.filter { $0.slot.right == side }
                let width = layout.split ? (side ? usable - left - gap : left) : usable
                let total = keys.reduce(0.0) { $0 + $1.slot.weight }
                let inset = !traits.wide && keys.first?.slot.action == .key("a") ? width / 20 : 0
                var x = side ? left + gap : 0
                for (i, key) in keys.enumerated() {
                    let leading = i == 0 ? inset : 0
                    let trailing = i == keys.count - 1 ? inset : 0
                    let w = (width - 2 * inset) * key.slot.weight / total + leading + trailing
                    key.faceInsets = (leading, trailing)
                    key.frame = CGRect(x: x, y: CGFloat(index) * h, width: w, height: h)
                    x += w
                }
            }
        }
    }

    fileprivate func down(_ key: KeyButton) {
        if swipe?.key !== key { cancelSwipe() }
        active.insert(ObjectIdentifier(key))
        if active.count == 1 { tracking?(true) }
        feedback?()
    }

    fileprivate func beginDeletion(_ key: KeyButton, unit: SwipeDeleteRange.Unit) {
        guard active.count == 1, active.contains(ObjectIdentifier(key)),
              let row = rows.first(where: { $0.contains(key) }),
              let deletion = prepareDeletion?(unit) else { return }
        // Keep the ruler on the same half of a split iPad keyboard.
        let strip = row.filter { $0.slot.right == key.slot.right }.reduce(key.frame) { $0.union($1.frame) }
        let ruler = SwipeDeleteRuler(area: bounds, key: key.frame, row: strip, topInset: popupTopInset,
                                     style: appearance, range: deletion.range)
        swipe = (key, deletion, ruler)
        addSubview(ruler)
    }

    fileprivate func updateDeletion(_ key: KeyButton, distance: CGFloat, moving: Bool) {
        guard let swipe, swipe.key === key else { return }
        if swipe.ruler.move(distance: distance, range: swipe.deletion.range), moving { deletionTick?() }
    }

    fileprivate func endDeletion(_ key: KeyButton, cancelled: Bool) {
        guard let drag = swipe, drag.key === key else { return }
        swipe = nil
        drag.ruler.dismiss(animated: !cancelled)
        if !cancelled, drag.ruler.step > 0 { drag.deletion.commit(drag.ruler.step) }
    }

    fileprivate func show(_ values: [String], for key: KeyButton) {
        guard !values.isEmpty else { return }
        let newKey = owner !== key
        owner = key
        let area = bounds.inset(by: UIEdgeInsets(top: -popupTopInset, left: 0, bottom: 0, right: 0))
        popup.show(values, anchor: key.frame, in: area, appearance: appearance, newKey: newKey)
    }

    fileprivate func trackChoice(_ point: CGPoint, for key: KeyButton) -> String? {
        guard key === owner else { return nil }
        return popup.highlight(popup.convert(point, from: key))
    }

    fileprivate func finish(_ key: KeyButton) {
        if owner === key {
            popup.dismiss()
            owner = nil
        }
        if active.remove(ObjectIdentifier(key)) != nil && active.isEmpty { tracking?(false) }
    }
}

private final class KeyButton: UIControl {
    weak var surface: KeyboardSurface?
    let slot: KeySlot
    private let face = UIView()
    private var main: UILabel?
    private var image: UIImageView?
    private var top: UILabel?
    private var bottom: UILabel?
    fileprivate var faceInsets = (CGFloat.zero, CGFloat.zero)
    private var traits: KeyTraits { surface?.traits ?? KeyTraits() }
    private var flick: Flick?
    private var start = CGPoint.zero
    private var cursorStep = 0
    private var consumed = false
    private var draggingDelete = false
    private var choosing = false
    private var holdTask: Task<Void, Never>?
    private var heldAction: KeyStroke?
    private var choices = [String]()
    private var isLetter: Bool { slot.action.text?.first?.isLetter == true }

    init(slot: KeySlot, surface: KeyboardSurface) {
        self.slot = slot
        self.surface = surface
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityTraits = [.keyboardKey]
        face.isUserInteractionEnabled = false
        addSubview(face)
        face.layer.cornerCurve = .continuous
        face.layer.shadowOffset = CGSize(width: 0, height: 1)
        face.layer.shadowRadius = 0.7
        accessibilityCustomActionsBlock = { [weak self] in self?.alternativeActions() }
    }
    required init?(coder: NSCoder) { fatalError() }

    private func label(_ existing: UILabel?, text: String?) -> UILabel? {
        guard let text else {
            existing?.removeFromSuperview()
            return nil
        }
        if let existing {
            existing.text = text
            return existing
        }
        let view = UILabel()
        view.text = text
        view.textAlignment = .center
        view.adjustsFontSizeToFitWidth = true
        view.minimumScaleFactor = 0.48
        face.addSubview(view)
        return view
    }

    func update(_ value: KeyTraits) {
        let action = slot.action
        let p = value.preferences
        let title = action.label(value)
        accessibilityLabel = action.spokenLabel(value)
        accessibilityTraits = action == .shift && value.shift != .off ? [.keyboardKey, .selected] : [.keyboardKey]
        if let name = action.symbol(value), let symbol = UIImage(systemName: name) {
            if let image {
                if image.image != symbol && surface?.appearance.motion == true && window != nil {
                    image.setSymbolImage(symbol, contentTransition: .replace, options: .speed(2))
                } else { image.image = symbol }
            } else {
                let icon = UIImageView(image: symbol)
                icon.contentMode = .scaleAspectFit
                face.addSubview(icon)
                image = icon
            }
        } else {
            main = label(main, text: title)
        }
        let catalog = KeyboardCatalog.bundled
        flick = catalog?.flick(action, mode: p.swipe, english: value.english, literalReturn: value.literalReturn)
        choices = action.text == nil ? [] : (catalog?.alternates(title) ?? [])
        if action == .key("."), [.url, .email].contains(value.field) { choices = [".com", ".cn", ".org", ".net"] }
        let showHints = p.hints && action != .space
        let rich = p.swipe == .rich
        let normal = rich || !showHints ? nil :
            catalog?.flick(action, mode: .up, english: value.english, literalReturn: value.literalReturn).up
        let upper = rich ? flick?.up : p.bottomHint ? nil : normal
        let lower = rich ? flick?.down : p.bottomHint ? normal : nil
        top = label(top, text: showHints ? upper?.label(value) : nil)
        bottom = label(bottom, text: showHints ? lower?.label(value) : nil)
        refreshColor()
        setNeedsLayout()
    }

    private func alternativeActions() -> [UIAccessibilityCustomAction]? {
        guard slot.action != .globe else { return nil }
        if slot.action == .delete {
            return [UIAccessibilityCustomAction(name: keyboardString("删除上一个词")) { [weak self] _ in
                guard let deletion = self?.surface?.prepareDeletion?(.word) else { return false }
                deletion.commit(1)
                return true
            }]
        }
        let alternatives = [flick?.up, flick?.down, longAction].compactMap { $0 } + choices.map(KeyStroke.literal)
        return alternatives.map { alternate in
            UIAccessibilityCustomAction(name: alternate.spokenLabel(traits)) { [weak self] _ in
                guard let action = self?.surface?.action else { return false }
                action(alternate)
                return true
            }
        }
    }

    override func accessibilityActivate() -> Bool {
        guard let action = surface?.action else { return false }
        action(isLetter ? .key(slot.action.label(traits)) : slot.action)
        return true
    }

    fileprivate func updateAppearance() {
        face.layer.removeAllAnimations()
        face.transform = .identity
        refreshColor()
        setNeedsLayout()
    }

    fileprivate func setLegendOpacity(_ opacity: CGFloat) {
        main?.alpha = opacity
        image?.alpha = opacity
    }

    private func refreshColor() {
        guard let style = surface?.appearance else { return }
        let special = slot.action.text == nil && slot.action != .space
        let accent = slot.action == .enter && !traits.literalReturn
        let lit = slot.action == .shift && traits.shift != .off
        face.backgroundColor = isHighlighted ? style.pressed : accent ? style.action :
            lit ? .white : special ? style.modifier : style.key
        let ink: UIColor = isHighlighted ? .label : accent ? style.actionInk : lit ? .black : .label
        main?.textColor = ink
        image?.tintColor = ink
        let hint = style.contrast || accent ? ink : ink.withAlphaComponent(0.84)
        top?.textColor = hint
        bottom?.textColor = hint
        face.layer.borderWidth = style.contrast ? 1 : 0
        face.layer.borderColor = style.contrast ? ink.resolvedColor(with: traitCollection).cgColor : nil
        face.layer.shadowOpacity = style.conserve || style.contrast || isHighlighted ? 0 : 0.14
    }

    override var isHighlighted: Bool {
        didSet {
            guard oldValue != isHighlighted else { return }
            // Feedback begins on touch-down. The control's hit region never moves.
            refreshColor()
            guard surface?.appearance.motion == true, window != nil else {
                face.transform = .identity
                return
            }
            let target = isHighlighted ? CGAffineTransform(scaleX: 0.96, y: 0.96) : .identity
            UIView.animate(springDuration: isHighlighted ? 0.075 : 0.15, bounce: 0,
                           options: [.allowUserInteraction, .beginFromCurrentState]) {
                self.face.transform = target
            }
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        guard bounds.width > 0, bounds.height > 0, let style = surface?.appearance else { return }
        let dx: CGFloat = bounds.width < 36 ? 2 : 3
        let dy: CGFloat = bounds.height < 42 ? 2 : 4
        let rect = bounds.inset(by: UIEdgeInsets(top: dy, left: dx + faceInsets.0, bottom: dy, right: dx + faceInsets.1))
        guard rect.width > 0, rect.height > 0 else { return }
        face.center = CGPoint(x: rect.midX, y: rect.midY)
        if face.bounds.size != rect.size {
            face.bounds = CGRect(origin: .zero, size: rect.size)
            face.layer.cornerRadius = min(traits.wide ? 12 : 10, min(rect.width, rect.height) * 0.28)
        }
        if style.conserve || style.contrast {
            face.layer.shadowPath = nil
        } else if face.layer.shadowPath?.boundingBox != face.bounds {
            face.layer.shadowPath = UIBezierPath(roundedRect: face.bounds, cornerRadius: face.layer.cornerRadius).cgPath
        }
        let size = rect.size
        let hint = min(CGFloat(traits.preferences.hintSize), size.height / 4)
        let rich = traits.preferences.swipe == .rich
        let hintFont = UIFont.systemFont(ofSize: hint, weight: style.bold ? .semibold : .medium)
        top?.font = hintFont
        bottom?.font = hintFont
        top?.textAlignment = rich ? .center : .right
        top?.frame = CGRect(x: 2, y: 0, width: max(0, size.width - 5), height: hint + 1)
        bottom?.frame = CGRect(x: 2, y: size.height - hint - 1, width: max(0, size.width - 4), height: hint + 1)
        let hinted = top != nil || bottom != nil
        let content = face.bounds.insetBy(dx: 1, dy: hinted ? hint * 0.85 : 0)
        let limit: CGFloat = slot.action.text == nil ? 16 : traits.wide ? 27 : 23
        let scaled = UIFontMetrics(forTextStyle: .body).scaledValue(for: limit, compatibleWith: traitCollection)
        main?.font = .systemFont(ofSize: max(8, min(scaled, content.height * 0.84)),
                                 weight: style.bold ? .semibold : .regular)
        main?.frame = content
        image?.frame = content.insetBy(dx: 2, dy: 1)
        image?.preferredSymbolConfiguration = .init(pointSize: min(22, max(10, content.height * 0.75)),
                                                     weight: style.bold ? .semibold : .regular)
    }

    private var longAction: KeyStroke? {
        switch slot.action {
        case .shift: .lock
        case .emoji: .language
        case .language, .nextSchema: .schemes
        case .enter: .emoji
        default: nil
        }
    }

    override func beginTracking(_ touch: UITouch, with event: UIEvent?) -> Bool {
        guard slot.action != .globe else { return true }
        start = touch.location(in: self)
        cursorStep = 0
        consumed = false
        draggingDelete = false
        choosing = false
        heldAction = isLetter ? .key(slot.action.label(traits)) : slot.action
        isHighlighted = true
        surface?.down(self)
        if traits.preferences.bubbles, slot.action.text != nil { surface?.show([slot.action.label(traits)], for: self) }
        guard slot.action == .delete || longAction != nil || !choices.isEmpty else { return true }
        holdTask = Task { [weak self, delay = traits.preferences.holdDelay] in
            do { try await Task.sleep(for: .milliseconds(delay)) } catch { return }
            guard let self, !consumed else { return }
            if slot.action == .delete {
                consumed = true
                while !Task.isCancelled && window != nil {
                    surface?.action?(.delete)
                    do { try await Task.sleep(for: .milliseconds(85)) } catch { return }
                }
            } else if let longAction {
                consumed = true
                surface?.action?(longAction)
            } else if !choices.isEmpty {
                choosing = true
                surface?.show(choices, for: self)
            }
        }
        return true
    }

    private func displacement(_ point: CGPoint) -> (CGFloat, CGFloat) { (point.x - start.x, point.y - start.y) }

    private func trackDeletion(_ point: CGPoint, moving: Bool) -> Bool {
        guard slot.action == .delete, let surface, heldAction != nil else { return false }
        let (x, y) = displacement(point)
        // A landscape number pad puts Backspace on the left.
        let unit: SwipeDeleteRange.Unit = traits.preferences.swipeDeleteByWord ? .word : .character
        guard let distance = unit.inwardDistance(dx: x, dy: y, keyOnLeft: frame.midX < surface.bounds.midX,
                                                 active: draggingDelete) else { return false }
        if !draggingDelete {
            guard moving else { return false }
            // A drag may take over a long press. Repeated deletions already sent
            // to the host are outside this new, reversible range.
            holdTask?.cancel()
            consumed = true
            draggingDelete = true
            isHighlighted = false
            surface.beginDeletion(self, unit: unit)
        }
        if abs(y) > max(64, bounds.height * 1.5) {
            surface.endDeletion(self, cancelled: true)
        } else {
            surface.updateDeletion(self, distance: distance, moving: moving)
        }
        return true
    }

    private func resolve(_ point: CGPoint) -> KeyStroke? {
        let (x, y) = displacement(point)
        let p = traits.preferences
        return flick?.resolve(dx: x, dy: y, threshold: Double(p.swipe == .rich ? p.richDistance : p.ordinaryDistance))
    }

    override func continueTracking(_ touch: UITouch, with event: UIEvent?) -> Bool {
        guard slot.action != .globe else { return true }
        guard heldAction != nil else { return false }
        let point = touch.location(in: self)
        if trackDeletion(point, moving: true) { return true }
        let (x, y) = displacement(point)
        if choosing {
            _ = surface?.trackChoice(point, for: self)
            return true
        }
        if abs(x) > 10 || abs(y) > 10 { holdTask?.cancel() }
        if slot.action == .space && traits.preferences.moveCursor && abs(x) > abs(y) {
            let step = Int(x / 12)
            if step != cursorStep {
                consumed = true
                surface?.cursor?(step - cursorStep)
                cursorStep = step
            }
        }
        let alternate = resolve(point)
        isHighlighted = bounds.insetBy(dx: -10, dy: -10).contains(point) || alternate != nil
        if !consumed, traits.preferences.bubbles, slot.action.text != nil {
            surface?.show([(alternate ?? slot.action).label(traits)], for: self)
        }
        return true
    }

    override func endTracking(_ touch: UITouch?, with event: UIEvent?) {
        defer { finish() }
        if draggingDelete {
            if let touch { _ = trackDeletion(touch.location(in: self), moving: false) }
            surface?.endDeletion(self, cancelled: touch == nil)
            return
        }
        guard !consumed, let point = touch?.location(in: self), slot.action != .globe else { return }
        if choosing {
            let selected = surface?.trackChoice(point, for: self) ?? (bounds.contains(point) ? choices.first : nil)
            if let selected { surface?.action?(.literal(selected)) }
        } else if let alternate = resolve(point) {
            surface?.action?(alternate)
        } else if let action = heldAction, bounds.insetBy(dx: -10, dy: -10).contains(point) {
            surface?.action?(action)
        }
    }

    private func finish() {
        if draggingDelete { surface?.endDeletion(self, cancelled: true) }
        draggingDelete = false
        holdTask?.cancel()
        holdTask = nil
        heldAction = nil
        isHighlighted = false
        surface?.finish(self)
    }
    override func cancelTracking(with event: UIEvent?) {
        finish()
        super.cancelTracking(with: event)
    }
}
