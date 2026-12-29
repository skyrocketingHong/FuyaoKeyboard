// SPDX-License-Identifier: LGPL-2.1-or-later
import UIKit

/// One reusable key preview. Only an expanded choice strip needs a glass layer.
final class ChoicePopup: UIView {
    private let indicator = UIView()
    private var glass: UIVisualEffectView?
    private var labels = [UILabel]()
    private var count = 0
    private var selected: Int?
    private var motion = false
    private var selectedInk = UIColor.label

    override init(frame: CGRect) {
        super.init(frame: frame)
        layer.cornerCurve = .continuous
        layer.cornerRadius = 13
        layer.shadowOffset = CGSize(width: 0, height: 2)
        layer.shadowRadius = 4
        indicator.cornerConfiguration = .corners(radius: .fixed(10))
        indicator.isHidden = true
        addSubview(indicator)
        isUserInteractionEnabled = false
        accessibilityElementsHidden = true
    }

    required init?(coder: NSCoder) { fatalError() }

    func dismiss() {
        isHidden = true
        layer.removeAllAnimations()
        transform = .identity
        indicator.layer.removeAllAnimations()
        indicator.isHidden = true
        selected = nil
        glass?.removeFromSuperview()
        glass = nil
    }

    func updateAppearance(_ appearance: KeyboardAppearance) {
        guard !isHidden else { return }
        motion = appearance.motion
        if !motion {
            layer.removeAllAnimations()
            indicator.layer.removeAllAnimations()
            transform = .identity
        }
        selectedInk = appearance.actionInk
        let useGlass = count > 1 && !appearance.opaque
        if useGlass && glass == nil {
            let view = UIVisualEffectView(effect: UIGlassEffect(style: .regular))
            view.cornerConfiguration = .corners(radius: .fixed(13))
            view.frame = bounds
            view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
            insertSubview(view, at: 0)
            glass = view
        } else if !useGlass {
            glass?.removeFromSuperview()
            glass = nil
        }
        backgroundColor = useGlass ? .clear : .tertiarySystemBackground
        layer.shadowOpacity = useGlass || appearance.conserve ? 0 : 0.2
        layer.borderWidth = appearance.contrast ? 1 : 0
        layer.borderColor = UIColor.label.resolvedColor(with: traitCollection).cgColor
        indicator.backgroundColor = appearance.action
        if let selected { labels[selected].textColor = selectedInk }
    }

    func show(_ values: [String], anchor: CGRect, in area: CGRect, appearance: KeyboardAppearance, newKey: Bool) {
        guard area.width > 0, area.height > 0, !values.isEmpty else { return }
        if !newKey && !isHidden && count == 1 && values.count == 1 && labels.first?.text == values.first { return }
        let entering = isHidden || newKey || values.count != count
        count = values.count
        while labels.count < count {
            let label = UILabel()
            label.textAlignment = .center
            label.adjustsFontSizeToFitWidth = true
            label.minimumScaleFactor = 0.45
            addSubview(label)
            labels.append(label)
        }
        let layout = ChoiceLayout(count: count, anchor: anchor, in: area)
        bounds = CGRect(origin: .zero, size: layout.frame.size)
        center = CGPoint(x: layout.frame.midX, y: layout.frame.midY)
        selected = nil
        indicator.isHidden = true
        for (i, label) in labels.enumerated() {
            label.isHidden = i >= count
            guard i < count else { continue }
            label.text = values[i]
            label.font = .systemFont(ofSize: min(layout.cell.height * 0.75, count == 1 ? 26 : 22),
                                     weight: appearance.bold ? .semibold : .regular)
            label.frame = layout.slot(i)
            label.textColor = .label
        }
        isHidden = false
        updateAppearance(appearance)
        if entering && motion {
            let direction: CGFloat = layout.frame.midY < anchor.midY ? 1 : -1
            let distance: CGFloat = count == 1 ? 3 : 6
            transform = CGAffineTransform(translationX: 0, y: direction * distance).scaledBy(x: 0.96, y: 0.96)
            UIView.animate(springDuration: count == 1 ? 0.10 : 0.18, bounce: 0,
                           options: [.allowUserInteraction, .beginFromCurrentState]) { self.transform = .identity }
        }
    }

    func highlight(_ point: CGPoint) -> String? {
        let next = labels.prefix(count).firstIndex { $0.frame.contains(point) }
        if next == selected { return next.flatMap { labels[$0].text } }
        if let selected { labels[selected].textColor = .label }
        let animate = selected != nil && motion
        selected = next
        guard let next else { indicator.isHidden = true; return nil }
        let target = labels[next].frame.insetBy(dx: 3, dy: 3)
        indicator.isHidden = false
        if animate {
            UIView.animate(withDuration: 0.08, delay: 0, options: [.beginFromCurrentState, .allowUserInteraction, .curveEaseOut]) {
                self.indicator.frame = target
            }
        } else { indicator.frame = target }
        labels[next].textColor = selectedInk
        return labels[next].text
    }
}
