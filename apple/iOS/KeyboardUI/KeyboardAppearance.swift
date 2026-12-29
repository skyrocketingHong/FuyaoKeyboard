// SPDX-License-Identifier: LGPL-2.1-or-later
import KeyboardCore
import UIKit

/// Resolve once per keyboard, including host appearance overrides. Only the
/// keycap fills are translucent; the extension uses UIKit's keyboard backdrop.
@MainActor
struct KeyboardAppearance {
    let key: UIColor
    let modifier: UIColor
    let pressed: UIColor
    let action: UIColor
    let actionInk: UIColor
    let contrast: Bool
    let bold: Bool
    let opaque: Bool
    let conserve: Bool
    let motion: Bool

    init(_ traits: UITraitCollection) {
        let dark = traits.userInterfaceStyle == .dark
        contrast = traits.accessibilityContrast == .high
        bold = traits.legibilityWeight == .bold
        conserve = traits.systemPrefersReducedResourceUsage
        opaque = UIAccessibility.isReduceTransparencyEnabled || contrast || conserve
        motion = !conserve && !UIAccessibility.isReduceMotionEnabled && !UIAccessibility.prefersCrossFadeTransitions
        key = (dark ? UIColor.systemGray3 : .systemBackground).withAlphaComponent(opaque ? 1 : 0.94)
        modifier = (dark ? UIColor.systemGray5 : .systemGray4).withAlphaComponent(opaque ? 1 : 0.82)
        pressed = dark ? .systemGray2 : .systemGray3
        action = UIColor.systemBlue.resolvedColor(with: traits)
        actionInk = KeyboardContrast.useBlack(on: action.cgColor) ? .black : .white
    }

    static func observe(_ view: UIView, change: Selector) {
        view.registerForTraitChanges(UITraitCollection.systemTraitsAffectingColorAppearance + [
            UITraitLegibilityWeight.self, UITraitPreferredContentSizeCategory.self,
            UITraitSystemPrefersReducedResourceUsage.self
        ], action: change)
        for name in [UIAccessibility.reduceTransparencyStatusDidChangeNotification,
                     UIAccessibility.reduceMotionStatusDidChangeNotification,
                     UIAccessibility.prefersCrossFadeTransitionsStatusDidChange] {
            NotificationCenter.default.addObserver(view, selector: change, name: name, object: nil)
        }
    }

    static func reveal(_ view: UIView) {
        guard view.window != nil, !view.traitCollection.systemPrefersReducedResourceUsage else { return }
        // Only animate foreground content. A visual effect or its ancestors
        // must stay at full opacity, and interactive frames stay in place.
        guard !UIAccessibility.isReduceMotionEnabled else { return }
        view.alpha = 0.62
        UIView.animate(withDuration: 0.14, delay: 0, options: [.beginFromCurrentState, .allowUserInteraction, .curveEaseOut]) {
            view.alpha = 1
        }
    }
}

/// UIInputView.Style.keyboard supplies blur only when UIKit attaches the
/// keyboard to a responder. The settings preview needs its own material.
final class KeyboardBackdrop: UIView {
    private let preview: UIVisualEffectView?

    init(previewing: Bool) {
        preview = previewing ? UIVisualEffectView() : nil
        super.init(frame: .zero)
        isUserInteractionEnabled = false
        accessibilityElementsHidden = true
        if let preview {
            preview.autoresizingMask = [.flexibleWidth, .flexibleHeight]
            preview.frame = bounds
            addSubview(preview)
        }
        KeyboardAppearance.observe(self, change: #selector(applyAppearance(_:)))
        applyAppearance(self)
    }

    required init?(coder: NSCoder) { fatalError() }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        applyAppearance(self)
    }

    @objc private func applyAppearance(_ sender: Any) {
        let opaque = KeyboardAppearance(traitCollection).opaque
        backgroundColor = opaque ? .systemGray5 : .clear
        if let preview {
            if opaque { preview.effect = nil }
            else if preview.effect == nil { preview.effect = UIBlurEffect(style: .systemMaterial) }
        }
    }
}
