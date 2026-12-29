// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit

/// Both the keyboard and the settings preview use a single semantic material.
/// A standalone panel blends with the text client behind its own window.
@MainActor
final class CandidateView: NSView {
    let header = NSStackView()
    let stack = NSStackView()
    private let scroll = NSScrollView()
    private let blur = NSVisualEffectView()
    let pager = NSGlassEffectView()
    let controls = NSStackView()

    init(preview: Bool = false) {
        super.init(frame: .zero)
        wantsLayer = true
        layer?.cornerRadius = 16
        layer?.cornerCurve = .continuous
        layer?.masksToBounds = true
        blur.frame = bounds
        blur.autoresizingMask = [.width, .height]
        blur.material = .popover
        blur.blendingMode = preview ? .withinWindow : .behindWindow
        blur.state = .active
        addSubview(blur)
        addSubview(header)
        addSubview(scroll)
        header.orientation = .horizontal
        header.alignment = .centerY
        header.edgeInsets = NSEdgeInsets(top: 0, left: 12, bottom: 0, right: 8)
        header.spacing = 6
        stack.spacing = 4
        scroll.drawsBackground = false
        scroll.documentView = stack
        scroll.autohidesScrollers = true
        scroll.scrollerStyle = .overlay

        controls.orientation = .horizontal
        controls.alignment = .centerY
        controls.spacing = 2
        controls.edgeInsets = NSEdgeInsets(top: 2, left: 4, bottom: 2, right: 4)
        controls.autoresizingMask = [.width, .height]
        pager.style = .regular
        pager.cornerRadius = 13
        pager.contentView = controls
        NSWorkspace.shared.notificationCenter.addObserver(
            self, selector: #selector(displayOptionsChanged(_:)),
            name: NSWorkspace.accessibilityDisplayOptionsDidChangeNotification, object: nil)
        applyDisplayOptions()
    }

    required init?(coder: NSCoder) { fatalError() }

    override func viewDidChangeEffectiveAppearance() {
        super.viewDidChangeEffectiveAppearance()
        applyDisplayOptions()
    }

    @objc private func displayOptionsChanged(_ notification: Notification) {
        applyDisplayOptions()
        if NSWorkspace.shared.accessibilityDisplayShouldReduceMotion { endTransition() }
        for view in stack.arrangedSubviews { view.needsDisplay = true }
    }

    private func applyDisplayOptions() {
        let settings = NSWorkspace.shared
        let opaque = settings.accessibilityDisplayShouldReduceTransparency
        let contrast = settings.accessibilityDisplayShouldIncreaseContrast
        blur.isHidden = opaque
        pager.effectIsInteractive = !settings.accessibilityDisplayShouldReduceMotion && !opaque
        effectiveAppearance.performAsCurrentDrawingAppearance {
            layer?.backgroundColor = opaque ? NSColor.windowBackgroundColor.cgColor : nil
            layer?.borderColor = (contrast ? NSColor.labelColor : NSColor.separatorColor).cgColor
            layer?.borderWidth = contrast ? 1 : 0.5
        }
    }

    func clear() {
        for container in [controls, header, stack] {
            for view in container.arrangedSubviews {
                container.removeArrangedSubview(view)
                view.removeFromSuperview()
            }
        }
        scroll.contentView.scroll(to: .zero)
    }

    func configure(vertical: Bool, preedit: String) {
        let margin: CGFloat = vertical ? 9 : 6
        stack.edgeInsets = NSEdgeInsets(top: 6, left: margin, bottom: 6, right: margin)
        stack.orientation = vertical ? .vertical : .horizontal
        stack.alignment = vertical ? .leading : .centerY
        if !preedit.isEmpty {
            let field = NSTextField(labelWithString: String(preedit.prefix(60)))
            field.lineBreakMode = .byTruncatingMiddle
            field.font = .systemFont(ofSize: 13, weight: .medium)
            field.textColor = .secondaryLabelColor
            field.setContentHuggingPriority(.defaultLow, for: .horizontal)
            field.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
            header.addArrangedSubview(field)
        }
        needsLayout = true
    }

    private var headerSize: NSSize { header.arrangedSubviews.isEmpty ? .zero : header.fittingSize }
    // A center-aligned NSStackView doesn't reserve asymmetric vertical insets.
    private var headerInset: CGFloat { header.arrangedSubviews.isEmpty ? 0 : 6 }

    var contentSize: NSSize {
        let top = headerSize
        let list = stack.fittingSize
        return NSSize(width: ceil(max(top.width, list.width)), height: ceil(headerInset + top.height + list.height))
    }

    override func layout() {
        super.layout()
        let top = headerSize
        let list = stack.fittingSize
        let height = max(0, bounds.height - headerInset - top.height)
        header.frame = NSRect(x: 0, y: height, width: bounds.width, height: top.height)
        header.isHidden = top.height == 0
        scroll.frame = NSRect(x: 0, y: 0, width: bounds.width, height: height)
        scroll.hasHorizontalScroller = list.width > bounds.width
        scroll.hasVerticalScroller = list.height > height
        stack.setFrameSize(list)
        stack.layoutSubtreeIfNeeded()
    }

    func reveal(_ button: CandidateButton?) {
        if let button { stack.scrollToVisible(button.frame.insetBy(dx: -4, dy: -4)) }
    }

    func endTransition() {
        stack.layer?.removeAllAnimations()
        stack.alphaValue = 1
    }

    func transition(animated: Bool) {
        // Keep rapid typing, repositioning and prediction updates immediate.
        if animated && !NSWorkspace.shared.accessibilityDisplayShouldReduceMotion {
            stack.alphaValue = 0.65
            NSAnimationContext.runAnimationGroup { context in
                context.duration = 0.12
                context.timingFunction = CAMediaTimingFunction(name: .easeOut)
                stack.animator().alphaValue = 1
            }
        } else {
            endTransition()
        }
    }
}
