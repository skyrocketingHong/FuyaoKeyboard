// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import KeyboardCore

struct SourceIndicatorContent: Equatable {
    let title: String
    let glyph: String
    let icon: NSImage?
    let locked: Bool
    let capsLock: Bool

    @MainActor var accessibilityTitle: String {
        var labels = [title.isEmpty ? glyph : title]
        if locked { labels.append(keyboardString("已锁定输入源")) }
        if capsLock { labels.append(keyboardString("锁定大写")) }
        return labels.formatted(.list(type: .and).locale(InterfaceLanguage.current.locale(following: .current)))
    }
}

enum SourceIndicatorStyle: String, CaseIterable, Codable, Sendable {
    case compact, icon, detailed
}

enum SourceIndicatorPosition: String, CaseIterable, Codable, Sendable {
    case pointer, top, bottom, caret

    /// Locate the display with its full bounds, then avoid its menu bar and Dock.
    func frame(fitting size: CGSize, pointer: CGPoint, caret: CGRect?,
               screens: [(frame: CGRect, visible: CGRect)]) -> CGRect? {
        guard size.width.isFinite, size.height.isFinite, size.width > 0, size.height > 0 else { return nil }
        let displays = screens.filter { !$0.visible.isEmpty && !$0.visible.isInfinite }
        let cursor = self == .caret ? caret.flatMap { rect -> CGRect? in
            guard rect.height > 0, rect.height.isFinite, rect.origin.x.isFinite, rect.midY.isFinite,
                  displays.contains(where: { $0.frame.contains(CGPoint(x: rect.origin.x, y: rect.midY)) &&
                      rect.height <= $0.frame.height }) else { return nil }
            return rect
        } : nil
        let point = cursor.map { CGPoint(x: $0.origin.x, y: $0.midY) } ?? pointer
        guard let display = displays.first(where: { $0.frame.contains(point) }) ?? displays.first else { return nil }
        let visible = display.visible
        let safe = visible.insetBy(dx: min(8, visible.width / 4), dy: min(8, visible.height / 4))
        let w = min(ceil(size.width), safe.width), h = min(ceil(size.height), safe.height)
        let x: CGFloat, y: CGFloat
        if let cursor {
            x = cursor.origin.x - w / 2
            y = cursor.maxY + 8 + h <= safe.maxY ? cursor.maxY + 8 : cursor.minY - 8 - h
        } else if self == .top || self == .bottom {
            x = safe.midX - w / 2
            y = self == .top ? safe.maxY - 16 - h : safe.minY + 16
        } else {
            x = pointer.x + 16 + w <= safe.maxX ? pointer.x + 16 : pointer.x - 16 - w
            y = pointer.y - 12 - h >= safe.minY ? pointer.y - 12 - h : pointer.y + 12
        }
        return CGRect(x: min(safe.maxX - w, max(safe.minX, x.rounded())),
                      y: min(safe.maxY - h, max(safe.minY, y.rounded())), width: w, height: h)
    }
}

/// Shared by the settings preview and the nonactivating panel.
@MainActor final class SourceIndicatorBadge: NSView {
    private let material = NSVisualEffectView()
    private let face = NSView()
    private let keycap = NSView()
    private let glyph = NSTextField(labelWithString: "")
    private let icon = NSImageView()
    private let name = NSTextField(labelWithString: "")
    private let lock = NSImageView()
    private let caps = NSImageView()
    private var content: SourceIndicatorContent?
    private var style: SourceIndicatorStyle = .compact
    private var keyWidth: CGFloat = 26
    private var nameWidth: CGFloat = 0

    init(content: SourceIndicatorContent, style: SourceIndicatorStyle) {
        super.init(frame: .zero)
        wantsLayer = true
        layer?.masksToBounds = true
        layer?.cornerRadius = 13
        layer?.cornerCurve = .continuous
        material.material = .menu
        material.state = .active
        material.blendingMode = .withinWindow
        face.wantsLayer = true
        keycap.wantsLayer = true
        keycap.layer?.cornerCurve = .continuous
        keycap.layer?.cornerRadius = 8
        addSubview(material)
        addSubview(face)
        for view in [keycap, name, lock, caps] { face.addSubview(view) }
        keycap.addSubview(glyph)
        keycap.addSubview(icon)
        glyph.alignment = .center
        name.font = .systemFont(ofSize: 13, weight: .medium)
        for field in [glyph, name] {
            field.maximumNumberOfLines = 1
            field.lineBreakMode = .byTruncatingTail
            field.textColor = .labelColor
        }
        icon.imageScaling = .scaleProportionallyUpOrDown
        for (view, symbol) in [(lock, "lock.fill"), (caps, "capslock.fill")] {
            view.image = NSImage(systemSymbolName: symbol, accessibilityDescription: nil)
            view.symbolConfiguration = .init(pointSize: 12, weight: .semibold)
            view.contentTintColor = .labelColor
        }
        setAccessibilityElement(true)
        setAccessibilityRole(.staticText)
        setAccessibilityChildren([])
        NSWorkspace.shared.notificationCenter.addObserver(self, selector: #selector(displayOptionsChanged),
            name: NSWorkspace.accessibilityDisplayOptionsDidChangeNotification, object: nil)
        update(content: content, style: style)
    }

    required init?(coder: NSCoder) { fatalError() }

    override func viewDidMoveToWindow() {
        super.viewDidMoveToWindow()
        material.blendingMode = window is SourceIndicatorPanel ? .behindWindow : .withinWindow
    }

    override func viewDidChangeEffectiveAppearance() {
        super.viewDidChangeEffectiveAppearance()
        applyAppearance()
    }

    @objc private func displayOptionsChanged() {
        if NSWorkspace.shared.accessibilityDisplayShouldReduceMotion { face.layer?.removeAnimation(forKey: "source") }
        applyAppearance()
    }

    private func applyAppearance() {
        let contrast = NSWorkspace.shared.accessibilityDisplayShouldIncreaseContrast
        let opaque = contrast || NSWorkspace.shared.accessibilityDisplayShouldReduceTransparency
        material.isHidden = opaque
        effectiveAppearance.performAsCurrentDrawingAppearance {
            layer?.backgroundColor = opaque ? NSColor.windowBackgroundColor.cgColor : nil
            layer?.borderColor = (contrast ? NSColor.labelColor : .separatorColor).cgColor
            layer?.borderWidth = contrast ? 1.5 : 0.5
            keycap.layer?.backgroundColor = NSColor.controlBackgroundColor.withAlphaComponent(opaque ? 1 : 0.8).cgColor
            keycap.layer?.borderWidth = contrast ? 1 : 0.5
            keycap.layer?.borderColor = (contrast ? NSColor.labelColor : .separatorColor).cgColor
        }
    }

    func update(content: SourceIndicatorContent, style: SourceIndicatorStyle) {
        applyAppearance()
        guard content != self.content || style != self.style else { return }
        if self.content != nil, window?.isVisible == true, !NSWorkspace.shared.accessibilityDisplayShouldReduceMotion {
            let fade = CATransition()
            fade.type = .fade
            fade.duration = 0.12
            face.layer?.add(fade, forKey: "source")
        }
        self.content = content
        self.style = style
        icon.image = style == .compact ? nil : content.icon
        icon.isHidden = icon.image == nil
        glyph.isHidden = !icon.isHidden
        glyph.stringValue = content.glyph.isEmpty ? String(content.title.prefix(1)) : content.glyph
        let size: CGFloat = glyph.stringValue.count > 2 ? 12 : 15
        let font = NSFont.systemFont(ofSize: size, weight: .semibold)
        glyph.font = font.fontDescriptor.withDesign(.rounded).flatMap { NSFont(descriptor: $0, size: size) } ?? font
        keyWidth = glyph.isHidden ? 26 : max(26, min(58, ceil(glyph.fittingSize.width) + 10))
        name.stringValue = content.title
        name.isHidden = style != .detailed || content.title.isEmpty
        nameWidth = name.isHidden ? 0 : min(180, ceil(name.fittingSize.width))
        lock.isHidden = !content.locked
        caps.isHidden = !content.capsLock
        setAccessibilityLabel(content.accessibilityTitle)
        invalidateIntrinsicContentSize()
        needsLayout = true
    }

    private var statusWidth: CGFloat { (lock.isHidden ? 0 : 19) + (caps.isHidden ? 0 : 19) }

    override var intrinsicContentSize: NSSize {
        let trailing: CGFloat = nameWidth > 0 || statusWidth > 0 ? 10 : 5
        let title = nameWidth > 0 ? nameWidth + 8 : 0
        return NSSize(width: 5 + keyWidth + title + statusWidth + trailing, height: 36)
    }

    override func layout() {
        super.layout()
        material.frame = bounds
        let size = intrinsicContentSize
        let width = min(bounds.width, size.width)
        face.frame = NSRect(x: (bounds.width - width) / 2, y: (bounds.height - size.height) / 2,
                            width: width, height: size.height)
        keycap.frame = NSRect(x: 5, y: 5, width: keyWidth, height: 26)
        icon.frame = keycap.bounds.insetBy(dx: 3, dy: 3)
        glyph.frame = NSRect(x: 0, y: floor((26 - glyph.fittingSize.height) / 2), width: keyWidth, height: glyph.fittingSize.height)
        var end = width - 10
        for view in [caps, lock] where !view.isHidden {
            view.frame = NSRect(x: end - 14, y: 10, width: 14, height: 16)
            end -= 19
        }
        let start = keycap.frame.maxX + 8
        name.frame = NSRect(x: start, y: floor((36 - name.fittingSize.height) / 2),
                            width: max(0, end - start), height: name.fittingSize.height)
    }
}

@MainActor private final class SourceIndicatorPanel: NSPanel {
    override var canBecomeKey: Bool { false }
    override var canBecomeMain: Bool { false }

    init(badge: SourceIndicatorBadge) {
        super.init(contentRect: NSRect(origin: .zero, size: badge.intrinsicContentSize),
                   styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: true)
        isReleasedWhenClosed = false
        ignoresMouseEvents = true
        hidesOnDeactivate = false
        level = .statusBar
        collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .canJoinAllApplications, .transient, .ignoresCycle]
        isOpaque = false
        backgroundColor = .clear
        hasShadow = true
        animationBehavior = .none
        contentView = badge
    }
}

@MainActor final class SourceIndicator {
    private var panel: SourceIndicatorPanel?
    private var dismissal: Task<Void, Never>?
    private var followPointer: Task<Void, Never>?
    private var generation = 0
    private(set) var isShowing = false

    isolated deinit {
        dismissal?.cancel()
        followPointer?.cancel()
        panel?.orderOut(nil)
    }

    func reposition(at caret: NSRect?, position: SourceIndicatorPosition = .caret) {
        guard isShowing, let panel else { return }
        let screens = NSScreen.screens.map { (frame: $0.frame, visible: $0.visibleFrame) }
        if let rect = position.frame(fitting: panel.frame.size, pointer: NSEvent.mouseLocation,
                                     caret: caret, screens: screens), rect != panel.frame {
            panel.setFrameOrigin(rect.origin)
        }
    }

    func show(_ content: SourceIndicatorContent, style: SourceIndicatorStyle,
              position: SourceIndicatorPosition, duration: Double, caret: NSRect? = nil) {
        dismissal?.cancel()
        followPointer?.cancel()
        generation &+= 1
        let badge: SourceIndicatorBadge
        if let existing = panel?.contentView as? SourceIndicatorBadge {
            badge = existing
            badge.update(content: content, style: style)
        } else {
            badge = SourceIndicatorBadge(content: content, style: style)
            panel = SourceIndicatorPanel(badge: badge)
        }
        let screens = NSScreen.screens.map { (frame: $0.frame, visible: $0.visibleFrame) }
        guard let panel, let frame = position.frame(fitting: badge.intrinsicContentSize, pointer: NSEvent.mouseLocation,
                                                      caret: caret, screens: screens) else {
            hide(immediately: true)
            return
        }
        if panel.frame != frame { panel.setFrame(frame, display: true) }
        isShowing = true
        if !panel.isVisible {
            panel.alphaValue = 0
            panel.orderFrontRegardless()
        }
        fade(panel, showing: true)
        if position == .pointer {
            followPointer = Task { [weak self] in
                var last = NSEvent.mouseLocation
                while !Task.isCancelled {
                    do { try await Task.sleep(for: .milliseconds(40)) } catch { return }
                    guard let self, isShowing else { return }
                    let point = NSEvent.mouseLocation
                    if point != last { reposition(at: nil, position: .pointer); last = point }
                }
            }
        }
        guard duration != 0 else { return }
        let delay = duration.isFinite && duration > 0 ? duration : 1
        dismissal = Task { [weak self] in
            do { try await Task.sleep(for: .seconds(delay)) } catch { return }
            guard !Task.isCancelled else { return }
            self?.hide()
        }
    }

    func hide(immediately: Bool = false) {
        isShowing = false
        followPointer?.cancel()
        followPointer = nil
        dismissal?.cancel()
        dismissal = nil
        generation &+= 1
        guard let panel, panel.isVisible else { return }
        if immediately {
            panel.orderOut(nil)
            panel.alphaValue = 0
        } else {
            fade(panel, showing: false)
        }
    }

    private func fade(_ panel: SourceIndicatorPanel, showing: Bool) {
        let revision = generation
        let target: CGFloat = showing ? 1 : 0
        if NSWorkspace.shared.accessibilityDisplayShouldReduceMotion {
            panel.alphaValue = target
            if !showing { panel.orderOut(nil) }
            return
        }
        NSAnimationContext.runAnimationGroup { context in
            context.duration = showing ? 0.12 : 0.18
            context.timingFunction = CAMediaTimingFunction(name: showing ? .easeOut : .easeIn)
            panel.animator().alphaValue = target
        } completionHandler: { [weak self] in
            guard !showing else { return }
            Task { @MainActor [weak self] in
                guard let self, generation == revision else { return }
                panel.orderOut(nil)
            }
        }
    }
}
