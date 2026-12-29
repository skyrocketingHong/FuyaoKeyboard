import AppKit
import KeyboardCore

@MainActor
final class CandidatePanel: NSPanel {
    private let stack = NSStackView()
    private let scroll = NSScrollView()
    private var choose: ((Int) -> Void)?
    private var forget: ((Int) -> Void)?
    private var track: ((Bool) -> Void)?
    override var canBecomeKey: Bool { false }
    override var canBecomeMain: Bool { false }

    init() {
        super.init(contentRect: .zero, styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: true)
        isReleasedWhenClosed = false
        level = .popUpMenu
        collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .transient, .ignoresCycle]
        hasShadow = true
        isOpaque = false
        backgroundColor = .clear
        hidesOnDeactivate = false
        let material = NSVisualEffectView()
        material.material = .popover
        material.state = .active
        material.wantsLayer = true
        material.layer?.cornerRadius = 12
        material.layer?.masksToBounds = true
        contentView = material
        stack.edgeInsets = NSEdgeInsets(top: 6, left: 8, bottom: 6, right: 8)
        stack.spacing = 3
        scroll.drawsBackground = false
        scroll.documentView = stack
        scroll.autohidesScrollers = true
        scroll.frame = material.bounds
        scroll.autoresizingMask = [.width, .height]
        material.addSubview(scroll)
    }

    func show(_ input: InputSession, at rect: NSRect, screen: NSScreen, filter: CandidateFilter) {
        let defaults = KeyboardStorage.defaults
        let vertical = defaults.bool(forKey: "verticalCandidates")
        stack.orientation = vertical ? .vertical : .horizontal
        stack.alignment = vertical ? .leading : .centerY
        stack.arrangedSubviews.forEach { stack.removeArrangedSubview($0); $0.removeFromSuperview() }
        choose = { [weak input] in input?.select($0) }
        forget = { [weak input] in input?.forget($0) }
        track = { [weak input] in input?.setTracking($0) }
        if !input.preedit.isEmpty && !defaults.bool(forKey: "hidePreedit") {
            let field = NSTextField(labelWithString: String(input.preedit.prefix(60)))
            field.textColor = .secondaryLabelColor
            stack.addArrangedSubview(field)
        }
        let groups = HanIndex.bundled?.filter(input.candidates, mode: filter) ??
            [CandidateGroup(heading: nil, words: input.candidates)]
        for group in groups {
            if let header = group.heading { stack.addArrangedSubview(NSTextField(labelWithString: header)) }
            for item in group.words {
                let number = input.number(for: item.index)
                let prefix = number.map { "\($0) " } ?? ""
                let note = defaults.bool(forKey: "hideComments") || item.comment.isEmpty ? "" : "  " + item.comment
                let button = NSButton(title: prefix + item.text + note, target: self, action: #selector(confirmCandidate))
                button.bezelStyle = .push
                button.font = .systemFont(ofSize: 16)
                button.tag = item.index
                button.setAccessibilityLabel(item.text)
                if number == input.highlight + 1 { button.bezelColor = .controlAccentColor }
                let menu = NSMenu()
                let remove = menu.addItem(withTitle: String(localized: "忘记此词"), action: #selector(removeWord), keyEquivalent: "")
                remove.target = self
                remove.tag = item.index
                button.menu = menu
                stack.addArrangedSubview(button)
            }
        }
        let bounds = screen.visibleFrame.insetBy(dx: 6, dy: 6)
        let size = stack.fittingSize
        stack.setFrameSize(size)
        scroll.hasHorizontalScroller = size.width > bounds.width
        scroll.hasVerticalScroller = size.height > bounds.height
        let w = min(bounds.width, max(size.width, 46))
        let h = min(bounds.height, max(size.height, 38))
        let x = min(max(bounds.minX, rect.minX), bounds.maxX - w)
        let below = rect.minY - h - 4
        let y = min(bounds.maxY - h, max(bounds.minY, below >= bounds.minY ? below : rect.maxY + 4))
        setFrame(NSRect(x: x, y: y, width: w, height: h), display: true)
        stack.scroll(NSPoint(x: 0, y: max(0, size.height - h)))
        orderFrontRegardless()
    }

    override func sendEvent(_ event: NSEvent) {
        if event.type == .leftMouseDown || event.type == .rightMouseDown {
            track?(true)
            defer { track?(false) }
            super.sendEvent(event)
        } else { super.sendEvent(event) }
    }

    @objc private func confirmCandidate(_ sender: NSButton) { choose?(sender.tag) }
    @objc private func removeWord(_ sender: NSMenuItem) { forget?(sender.tag) }
}
