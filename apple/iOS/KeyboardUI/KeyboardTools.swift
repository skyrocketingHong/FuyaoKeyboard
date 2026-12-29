// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import UIKit

@MainActor
struct KeyboardTool {
    let name: String
    let image: String

    init(_ id: String, split: Bool = false) {
        (name, image) = switch id {
        case "schemas": (keyboardString("输入方案"), "character.bubble")
        case "convert": (keyboardString("转换工具"), "arrow.triangle.2.circlepath")
        case "clipboard": (keyboardString("剪贴板"), "clipboard")
        case "phrases": (keyboardString("常用语"), "text.quote")
        case "symbols": (keyboardString("符号"), "number")
        case "emoji": (keyboardString("表情"), "face.smiling")
        case "faces": (keyboardString("颜文字"), "face.dashed")
        case "options": (keyboardString("方案开关"), "switch.2")
        case "split": (split ? keyboardString("完整键盘") : keyboardString("分隔键盘"), "rectangle.split.2x1")
        default: (id, "ellipsis")
        }
    }
}

@MainActor
func keyboardButton(_ label: String, image: String? = nil, action: @escaping @MainActor () -> Void) -> UIButton {
    let button = UIButton(type: .system)
    button.accessibilityLabel = label
    button.tintColor = .label
    if let image, let symbol = UIImage(systemName: image) {
        button.setImage(symbol, for: .normal)
    } else {
        button.setTitle(label, for: .normal)
        button.titleLabel?.font = UIFontMetrics(forTextStyle: .callout)
            .scaledFont(for: .systemFont(ofSize: 16, weight: .medium), maximumPointSize: 21)
        button.titleLabel?.adjustsFontForContentSizeCategory = true
        button.titleLabel?.adjustsFontSizeToFitWidth = true
    }
    button.addAction(UIAction { _ in action() }, for: .touchUpInside)
    return button
}

@MainActor
func candidateButton(_ word: Candidate, tracking: @escaping (Bool) -> Void,
                     select: @escaping (Int) -> Void) -> UIButton {
    let button = keyboardButton(word.text) { select(word.index) }
    if !word.comment.isEmpty {
        var config = UIButton.Configuration.plain()
        config.title = word.text
        config.subtitle = word.comment
        config.titleAlignment = .center
        config.contentInsets = .init(top: 0, leading: 4, bottom: 0, trailing: 4)
        config.subtitleTextAttributesTransformer = .init { input in
            var output = input
            output.font = .systemFont(ofSize: 11)
            return output
        }
        button.configuration = config
        button.accessibilityLabel = word.text + " " + word.comment
    } else {
        button.titleLabel?.font = UIFontMetrics(forTextStyle: .title3)
            .scaledFont(for: .systemFont(ofSize: 20), maximumPointSize: 25)
    }
    button.addAction(UIAction { _ in tracking(true) }, for: .touchDown)
    button.addAction(UIAction { _ in tracking(false) }, for: [.touchUpInside, .touchUpOutside, .touchCancel])
    return button
}

/// Keep the two edge actions stationary while the middle scrolls.
final class KeyboardBar: UIView {
    private let scroll = UIScrollView()
    private var middle: [UIControl] = []
    private var marker: UIView?
    private var markedIndex: Int?
    private var head: UIButton?
    private var tail: UIButton?
    private var spread = false
    private var widths: [CGFloat] = []

    override init(frame: CGRect) {
        super.init(frame: frame)
        scroll.showsHorizontalScrollIndicator = false
        scroll.delaysContentTouches = false
        scroll.contentInsetAdjustmentBehavior = .never
        addSubview(scroll)
        registerForTraitChanges([UITraitPreferredContentSizeCategory.self, UITraitLegibilityWeight.self]) {
            (bar: KeyboardBar, _) in bar.measureItems()
        }
    }
    required init?(coder: NSCoder) { fatalError() }

    func set(_ buttons: [UIControl], leading: UIButton? = nil, trailing: UIButton? = nil,
             distribute: Bool = false, reset: Bool = true) {
        marker?.isHidden = true
        markedIndex = nil
        middle.forEach { $0.removeFromSuperview() }
        head?.removeFromSuperview()
        tail?.removeFromSuperview()
        middle = buttons
        head = leading
        tail = trailing
        if let leading { addSubview(leading) }
        if let trailing { addSubview(trailing) }
        for button in buttons { scroll.addSubview(button) }
        measureItems()
        spread = distribute
        if reset { scroll.contentOffset = .zero }
        setNeedsLayout()
    }

    private func measureItems() {
        widths = middle.map { max(44, $0.intrinsicContentSize.width + 16) }
        setNeedsLayout()
    }

    func tools(_ traits: KeyTraits, leading: UIButton? = nil, trailing: UIButton? = nil,
               action: @escaping (String) -> Void) {
        let p = traits.preferences
        let tools = p.toolbar.filter { $0 != "split" || traits.wide }.map { id in
            let item = KeyboardTool(id, split: p.split)
            return keyboardButton(item.name, image: item.image) { action(id) }
        }
        set(tools, leading: leading, trailing: trailing, distribute: true, reset: false)
    }

    func modes(_ titles: [String], label: String, selected: Int, leading: UIButton?, trailing: UIButton,
               accessory: UIButton? = nil, action: @escaping (Int) -> Void) {
        let selector: KeyboardSelector
        if let active = middle.first as? KeyboardSelector, active.titles == titles,
           (leading == nil) == (head == nil), (accessory == nil) == (middle.count == 1) {
            selector = active
        } else {
            selector = KeyboardSelector(titles: titles, label: label)
            var controls: [UIControl] = [selector]
            if let accessory { controls.append(accessory) }
            set(controls, leading: leading, trailing: trailing)
        }
        selector.select(selected)
        selector.onChange = action
    }

    func mark(_ index: Int) {
        guard middle.indices.contains(index), markedIndex != index else { return }
        layoutIfNeeded()
        let indicator = marker ?? UIView()
        if marker == nil {
            indicator.isUserInteractionEnabled = false
            indicator.backgroundColor = .secondarySystemFill
            indicator.cornerConfiguration = .capsule()
            scroll.insertSubview(indicator, at: 0)
            marker = indicator
        }
        let animate = markedIndex != nil && !UIAccessibility.isReduceMotionEnabled &&
            !traitCollection.systemPrefersReducedResourceUsage
        if let previous = markedIndex { middle[previous].accessibilityTraits.remove(.selected) }
        middle[index].accessibilityTraits.insert(.selected)
        markedIndex = index
        let frame = middle[index].frame
        indicator.isHidden = false
        guard frame.height > 8 else { return }
        let target = frame.insetBy(dx: 2, dy: 4)
        if animate {
            UIView.animate(springDuration: 0.18, bounce: 0, options: [.allowUserInteraction, .beginFromCurrentState]) {
                indicator.frame = target
            }
        } else { indicator.frame = target }
        scroll.scrollRectToVisible(frame, animated: animate)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let h = bounds.height
        let leading: CGFloat = head == nil ? 0 : 44
        let trailing: CGFloat = tail == nil ? 0 : 44
        head?.frame = CGRect(x: 0, y: 0, width: leading, height: h)
        tail?.frame = CGRect(x: bounds.width - trailing, y: 0, width: trailing, height: h)
        scroll.frame = CGRect(x: leading, y: 0, width: max(0, bounds.width - leading - trailing), height: h)
        var x: CGFloat = 0
        for (i, button) in middle.enumerated() {
            let width: CGFloat
            if button is KeyboardSelector {
                width = max(44, scroll.bounds.width - widths.dropFirst().reduce(0, +))
            } else {
                width = spread ? max(widths[i], scroll.bounds.width / CGFloat(middle.count)) : widths[i]
            }
            button.frame = CGRect(x: x, y: 0, width: width, height: h)
            x += width
        }
        scroll.contentSize = CGSize(width: x, height: h)
        if let markedIndex, h > 8 { marker?.frame = middle[markedIndex].frame.insetBy(dx: 2, dy: 4) }
    }
}

/// Wrapping rows for filtered candidates and scheme choices.
final class KeyboardPanel: UIScrollView {
    private var rows = [[UIButton]]()
    private var fullWidth = false

    func set(_ groups: [[UIButton]], fullWidth: Bool = false, reset: Bool = true) {
        rows.joined().forEach { $0.removeFromSuperview() }
        self.fullWidth = fullWidth
        rows = groups
        contentInsetAdjustmentBehavior = .never
        delaysContentTouches = false
        rows.joined().forEach { addSubview($0) }
        if reset { contentOffset = .zero }
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let width = bounds.width
        guard width > 0 else { return }
        var y: CGFloat = 0
        for row in rows where !row.isEmpty {
            var x: CGFloat = 0
            for button in row {
                let w = fullWidth ? width : min(width, max(44, button.intrinsicContentSize.width + 20))
                if x + w > width { x = 0; y += 44 }
                button.frame = CGRect(x: x, y: y, width: w, height: 44)
                x += w
            }
            y += 44
        }
        let next = CGSize(width: width, height: y)
        if next != contentSize { contentSize = next }
    }
}
