// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit

/// The text client is in a different window. Use a single behind-window
/// material; the controls have no per-candidate backdrop or screen capture.
@MainActor
final class CandidateBackdrop: NSView {
    private let blur = NSVisualEffectView()
    let pager = NSGlassEffectView()
    let controls = NSStackView()

    override init(frame: NSRect) {
        super.init(frame: frame)
        wantsLayer = true
        layer?.cornerRadius = 16
        layer?.cornerCurve = .continuous
        layer?.masksToBounds = true
        blur.frame = bounds
        blur.autoresizingMask = [.width, .height]
        blur.material = .popover
        blur.blendingMode = .behindWindow
        blur.state = .active
        addSubview(blur)

        controls.orientation = .horizontal
        controls.alignment = .centerY
        controls.spacing = 2
        controls.edgeInsets = NSEdgeInsets(top: 2, left: 4, bottom: 2, right: 4)
        controls.autoresizingMask = [.width, .height]
        pager.style = .regular
        pager.cornerRadius = 13
        pager.contentView = controls
        NSWorkspace.shared.notificationCenter.addObserver(
            self, selector: #selector(applyDisplayOptions),
            name: NSWorkspace.accessibilityDisplayOptionsDidChangeNotification, object: nil)
        applyDisplayOptions()
    }

    required init?(coder: NSCoder) { fatalError() }

    override func viewDidChangeEffectiveAppearance() {
        super.viewDidChangeEffectiveAppearance()
        applyDisplayOptions()
    }

    @objc private func applyDisplayOptions() {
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
}
