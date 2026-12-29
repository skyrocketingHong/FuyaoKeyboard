// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import UIKit

func keyboardString(_ key: String.LocalizationValue) -> String {
    String(localized: key)
}

enum ShiftState { case off, once, locked }

struct KeyTraits: Equatable {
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
    func label(_ traits: KeyTraits) -> String {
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

    func spokenLabel(_ traits: KeyTraits) -> String {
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

    func symbol(_ traits: KeyTraits) -> String? {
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
    var installGlobe: ((UIControl) -> Void)?
    var tracking: ((Bool) -> Void)?
    private var traits = KeyTraits()
    private var layout: KeyboardLayout?
    private var rows = [[KeyButton]]()
    private var active = Set<ObjectIdentifier>()
    private let popup = ChoicePopup()
    private weak var owner: KeyButton?

    override init(frame: CGRect) {
        super.init(frame: frame)
        isMultipleTouchEnabled = true
        semanticContentAttribute = .forceLeftToRight
        addSubview(popup)
        popup.isHidden = true
    }
    required init?(coder: NSCoder) { fatalError() }

    func configure(_ value: KeyTraits) {
        guard layout == nil || value != traits else { return }
        let next = KeyboardLayout(field: value.field, wide: value.wide, landscape: value.landscape,
                                  globe: value.globe, preferences: value.preferences)
        let rebuild = next.rows != layout?.rows
        traits = value
        layout = next
        if rebuild {
            cancelTouches()
            rows.flatMap { $0 }.forEach { $0.removeFromSuperview() }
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
        setNeedsLayout()
    }

    func cancelTouches() {
        for key in rows.joined() { key.cancelTracking(with: nil) }
        owner = nil
        popup.isHidden = true
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        guard let layout, !rows.isEmpty else { return }
        let h = bounds.height / CGFloat(rows.count)
        let usable = bounds.width
        let gap = layout.split ? usable * CGFloat(traits.preferences.splitGap) / 100 : 0
        let left = (usable - gap) * CGFloat(traits.preferences.splitBias) / 100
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
        active.insert(ObjectIdentifier(key))
        if active.count == 1 { tracking?(true) }
        feedback?()
    }

    fileprivate func show(_ values: [String], for key: KeyButton) {
        guard !values.isEmpty else { return }
        owner = key
        popup.show(values, anchor: key.frame, in: bounds)
    }

    fileprivate func trackChoice(_ point: CGPoint, for key: KeyButton) -> String? {
        guard key === owner else { return nil }
        return popup.highlight(popup.convert(point, from: key))
    }

    fileprivate func finish(_ key: KeyButton) {
        if owner === key {
            popup.isHidden = true
            owner = nil
        }
        if active.remove(ObjectIdentifier(key)) != nil && active.isEmpty { tracking?(false) }
    }
}

private final class KeyButton: UIControl {
    weak var surface: KeyboardSurface?
    let slot: KeySlot
    private let face = UIView()
    private let main = UILabel()
    private let image = UIImageView()
    private let top = UILabel()
    private let bottom = UILabel()
    fileprivate var faceInsets = (CGFloat.zero, CGFloat.zero)
    private var traits = KeyTraits()
    private var flick: Flick?
    private var start = CGPoint.zero
    private var cursorStep = 0
    private var consumed = false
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
        for label in [main, top, bottom] {
            label.textAlignment = .center
            label.adjustsFontSizeToFitWidth = true
            label.minimumScaleFactor = 0.48
            face.addSubview(label)
        }
        image.contentMode = .scaleAspectFit
        face.addSubview(image)
        face.layer.cornerCurve = .continuous
        face.layer.shadowOffset = CGSize(width: 0, height: 1)
        face.layer.shadowOpacity = 0.16
        face.layer.shadowRadius = 0.8
    }
    required init?(coder: NSCoder) { fatalError() }

    func update(_ value: KeyTraits) {
        traits = value
        let action = slot.action
        let p = value.preferences
        let label = action.label(value)
        accessibilityLabel = action.spokenLabel(value)
        accessibilityTraits = action == .shift && value.shift != .off ? [.keyboardKey, .selected] : [.keyboardKey]
        image.image = action.symbol(value).flatMap { UIImage(systemName: $0) }
        main.text = image.image == nil ? label : nil
        let catalog = KeyboardCatalog.bundled
        flick = catalog?.flick(action, mode: p.swipe, english: value.english, literalReturn: value.literalReturn)
        choices = action.text == nil ? [] : (catalog?.alternates(label) ?? [])
        if action == .key("."), [.url, .email].contains(value.field) { choices = [".com", ".cn", ".org", ".net"] }
        let showHints = p.hints && action != .space
        let rich = p.swipe == .rich
        let normal = catalog?.flick(action, mode: .up, english: value.english, literalReturn: value.literalReturn).up
        top.text = showHints ? (rich ? flick?.up : p.bottomHint ? nil : normal)?.label(value) : nil
        bottom.text = showHints ? (rich ? flick?.down : p.bottomHint ? normal : nil)?.label(value) : nil
        configureAccessibility()
        refreshColor()
        setNeedsLayout()
    }

    private func configureAccessibility() {
        guard slot.action != .globe else { return }
        var actions = [UIAccessibilityCustomAction]()
        for alternate in [flick?.up, flick?.down, longAction].compactMap({ $0 }) + choices.map(KeyStroke.literal) {
            actions.append(UIAccessibilityCustomAction(name: alternate.spokenLabel(traits)) { [weak self] _ in
                self?.surface?.action?(alternate)
                return true
            })
        }
        accessibilityCustomActions = actions
    }

    override func accessibilityActivate() -> Bool {
        surface?.action?(slot.action)
        return true
    }

    private func refreshColor() {
        let special = slot.action.text == nil && slot.action != .space
        let accent = slot.action == .enter && !traits.literalReturn
        let lit = slot.action == .shift && traits.shift != .off
        face.backgroundColor = isHighlighted ? .systemGray3 : accent ? .systemBlue :
            lit ? .white : special ? .systemGray4 : .secondarySystemGroupedBackground
        let color: UIColor = accent ? .white : lit ? .black : .label
        main.textColor = color
        image.tintColor = color
        top.textColor = color.withAlphaComponent(traitCollection.accessibilityContrast == .high ? 1 : 0.78)
        bottom.textColor = top.textColor
        face.layer.borderWidth = traitCollection.accessibilityContrast == .high ? 1 : 0
        face.layer.borderColor = UIColor.label.cgColor
    }
    override var isHighlighted: Bool { didSet { refreshColor() } }

    override func layoutSubviews() {
        super.layoutSubviews()
        let dx: CGFloat = bounds.width < 36 ? 2 : 3
        let dy: CGFloat = bounds.height < 42 ? 2 : 4
        face.frame = bounds.inset(by: UIEdgeInsets(top: dy, left: dx + faceInsets.0, bottom: dy, right: dx + faceInsets.1))
        let size = face.bounds.size
        face.layer.cornerRadius = min(10, min(size.width, size.height) * 0.26)
        face.layer.shadowPath = UIBezierPath(roundedRect: face.bounds, cornerRadius: face.layer.cornerRadius).cgPath
        let hint = min(CGFloat(traits.preferences.hintSize), size.height / 4)
        let rich = traits.preferences.swipe == .rich
        top.font = .systemFont(ofSize: hint, weight: .medium)
        bottom.font = top.font
        top.textAlignment = rich ? .center : .right
        top.frame = CGRect(x: 2, y: 0, width: max(0, size.width - 5), height: hint + 1)
        bottom.frame = CGRect(x: 2, y: size.height - hint - 1, width: max(0, size.width - 4), height: hint + 1)
        let hinted = top.text != nil || bottom.text != nil
        let content = face.bounds.insetBy(dx: 1, dy: hinted ? hint * 0.85 : 0)
        let maxSize: CGFloat = slot.action.text == nil ? 16 : traits.wide ? 27 : 23
        main.font = .systemFont(ofSize: max(8, min(maxSize, content.height * 0.84)))
        main.frame = content
        image.frame = content.insetBy(dx: 2, dy: 1)
        image.preferredSymbolConfiguration = .init(pointSize: min(22, max(10, content.height * 0.75)))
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
        choosing = false
        heldAction = isLetter ? .key(slot.action.label(traits)) : slot.action
        isHighlighted = true
        surface?.down(self)
        if traits.preferences.bubbles, slot.action.text != nil { surface?.show([slot.action.label(traits)], for: self) }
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
    private func resolve(_ point: CGPoint) -> KeyStroke? {
        let (x, y) = displacement(point)
        let p = traits.preferences
        return flick?.resolve(dx: x, dy: y, threshold: Double(p.swipe == .rich ? p.richDistance : p.ordinaryDistance))
    }

    override func continueTracking(_ touch: UITouch, with event: UIEvent?) -> Bool {
        guard slot.action != .globe else { return true }
        let point = touch.location(in: self)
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

private final class ChoicePopup: UIView {
    private var labels: [UILabel] = []
    private var count = 0

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .secondarySystemGroupedBackground
        layer.cornerCurve = .continuous
        layer.cornerRadius = 12
        layer.shadowOpacity = 0.22
        layer.shadowRadius = 5
        isUserInteractionEnabled = false
        accessibilityElementsHidden = true
    }
    required init?(coder: NSCoder) { fatalError() }

    func show(_ values: [String], anchor: CGRect, in area: CGRect) {
        count = values.count
        while labels.count < count {
            let label = UILabel()
            label.textAlignment = .center
            label.adjustsFontSizeToFitWidth = true
            label.minimumScaleFactor = 0.45
            label.layer.cornerRadius = 8
            label.clipsToBounds = true
            addSubview(label)
            labels.append(label)
        }
        let columns = max(1, min(count, Int(area.width / 34)))
        let rows = (count + columns - 1) / columns
        let w = min(area.width / CGFloat(columns), count == 1 ? 50 : 42)
        let h = min(area.height / CGFloat(rows), count == 1 ? 48 : 40)
        let width = w * CGFloat(columns), height = h * CGFloat(rows)
        let x = max(0, min(area.width - width, anchor.midX - width / 2))
        let y = anchor.minY >= height ? anchor.minY - height : max(0, min(area.height - height, anchor.maxY))
        frame = CGRect(x: x, y: y, width: width, height: height)
        for (i, label) in labels.enumerated() {
            label.isHidden = i >= count
            guard i < count else { continue }
            label.text = values[i]
            label.font = .systemFont(ofSize: count == 1 ? 26 : min(h * 0.8, 22))
            label.frame = CGRect(x: CGFloat(i % columns) * w, y: CGFloat(i / columns) * h, width: w, height: h)
            label.backgroundColor = .clear
            label.textColor = .label
        }
        isHidden = false
    }

    func highlight(_ point: CGPoint) -> String? {
        var selected: String?
        for label in labels.prefix(count) {
            let active = label.frame.contains(point)
            label.backgroundColor = active ? .systemBlue : .clear
            label.textColor = active ? .white : .label
            if active { selected = label.text }
        }
        return selected
    }
}
