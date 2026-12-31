// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import KeyboardCore

enum CandidateTab: CaseIterable {
    case frequency, radical, strokes, emoji, components
    var title: LocalizedStringResource {
        switch self {
        case .frequency: "词频"
        case .radical: "部首"
        case .strokes: "笔画"
        case .emoji: "表情"
        case .components: "拆字"
        }
    }
    var filter: CandidateFilter {
        switch self {
        case .frequency, .components: .all
        case .radical: .radical
        case .strokes: .strokes
        case .emoji: .emoji
        }
    }
}

@MainActor private final class CandidateDocument: NSView {
    override var isFlipped: Bool { true }
    var lines = [CGFloat]()
    var thickness: CGFloat = 0
    var separator = NSColor.separatorColor
    override func draw(_ dirtyRect: NSRect) {
        guard thickness > 0 else { return }
        separator.setFill()
        for y in lines where dirtyRect.minY <= y && dirtyRect.maxY >= y {
            NSRect(x: 0, y: y, width: bounds.width, height: thickness).fill()
        }
    }
}

/// Both the keyboard and the settings preview use the same AppKit controls,
/// text metrics and scrolling. Only the source of the backdrop differs.
@MainActor
final class CandidateView: NSView {
    // Keep the final grid geometry fixed while the window reveals its rows.
    var revealSize: NSSize? {
        didSet {
            if revealSize != oldValue { laidOutSize = nil; needsLayout = true }
        }
    }
    // The scroll view clips the final text layout as the trailing edge moves.
    // The disclosure follows the live window edge throughout the resize.
    var revealingWidth = false {
        didSet { if revealingWidth != oldValue { laidOutSize = nil; needsLayout = true } }
    }
    private let canvas = NSView()
    private let header = NSStackView()
    private let scroll = NSScrollView()
    private let document = CandidateDocument()
    private let blur = NSVisualEffectView()
    private let tint = NSView()
    private let disclosure = NSButton()
    private let divider = NSView()
    private let footer = NSStackView()
    private let pager = NSGlassEffectView()
    private let controls = NSStackView()
    private var headings = Set<Int>()
    private var style = CandidateStyle()
    private var fonts = CandidateTypography(CandidateStyle())
    private var expanded = false
    private var canExpand = false
    private struct Controls: Equatable {
        let tab: CandidateTab?
        let preedit: String
        let page: Int
        let last: Bool
        let conversion: Bool
        let darkOverride: Bool?
        let language: InterfaceLanguage
    }
    private var configuration: Controls?
    private var pending = [NSView]()
    private var reusable = [NSView]()
    private var laidOutSize: NSSize?
    private var sizing: CandidateFlow?
    private var compactRow: CandidateFlow?
    private var movingCells: [(view: NSView, row: CGRect, grid: CGRect)] = []
    private(set) var compactHeight: CGFloat?
    private var itemSizes = [NSSize]()
    private var naturalHeaderWidth: CGFloat = 0
    private var codeWidth: CGFloat = 0
    private var hasFooter: Bool { expanded && style.showFilters }
    private var dark: Bool { effectiveAppearance.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua }
    private var inset: CGFloat { style[.inset] }
    private var headerHeight: CGFloat { header.arrangedSubviews.isEmpty ? 0 : ceil(header.fittingSize.height) + (style.mode == .paged ? 10 : 7) }
    private var footerHeight: CGFloat { hasFooter ? max(38, style[.controlSize] + 22) : 0 }
    private var arrowWidth: CGFloat {
        canExpand && !expanded && style.mode == .compact ? CandidateStyle.disclosureWidth : 0
    }
    var toggleExpanded: (() -> Void)?
    var changeTab: ((CandidateTab) -> Void)?
    var pageAction: ((Int) -> Void)?
    var more: (() -> Void)?
    var offset: NSPoint { scroll.contentView.bounds.origin }

    init(preview: Bool = false) {
        super.init(frame: .zero)
        wantsLayer = true
        layer?.cornerCurve = .continuous
        layer?.masksToBounds = true
        // A nonactivating panel must sample the actual client window underneath it.
        blur.material = .menu
        blur.blendingMode = preview ? .withinWindow : .behindWindow
        blur.state = .active
        tint.wantsLayer = true
        divider.wantsLayer = true
        canvas.autoresizesSubviews = false
        for view in [blur, tint, canvas] { addSubview(view) }
        for view in [header, scroll, footer, divider, disclosure] { canvas.addSubview(view) }
        for stack in [header, controls, footer] {
            stack.orientation = .horizontal
            stack.alignment = .centerY
            stack.spacing = 0
        }
        header.spacing = 6
        header.edgeInsets = NSEdgeInsets(top: 0, left: 10, bottom: 0, right: 8)
        scroll.drawsBackground = false
        scroll.documentView = document
        scroll.autohidesScrollers = true
        scroll.scrollerStyle = .overlay
        scroll.contentView.postsBoundsChangedNotifications = true
        NotificationCenter.default.addObserver(self, selector: #selector(didScroll),
            name: NSView.boundsDidChangeNotification, object: scroll.contentView)
        controls.spacing = 5
        controls.edgeInsets = NSEdgeInsets(top: 1, left: 6, bottom: 1, right: 6)
        controls.autoresizingMask = [.width, .height]
        pager.style = .regular
        pager.cornerRadius = 13
        pager.contentView = controls
        footer.distribution = .fillEqually
        footer.wantsLayer = true
        footer.layer?.cornerRadius = 7
        disclosure.isBordered = false
        disclosure.title = ""
        disclosure.target = self
        disclosure.action = #selector(toggle)
        NotificationCenter.default.addObserver(self, selector: #selector(displayOptionsChanged),
            name: NSColor.systemColorsDidChangeNotification, object: nil)
        NSWorkspace.shared.notificationCenter.addObserver(
            self, selector: #selector(displayOptionsChanged),
            name: NSWorkspace.accessibilityDisplayOptionsDidChangeNotification, object: nil)
    }

    required init?(coder: NSCoder) { fatalError() }

    override func viewDidChangeEffectiveAppearance() {
        super.viewDidChangeEffectiveAppearance()
        applyDisplayOptions()
    }

    @objc private func displayOptionsChanged() {
        applyDisplayOptions()
    }

    private func applyDisplayOptions() {
        let settings = NSWorkspace.shared
        let contrast = settings.accessibilityDisplayShouldIncreaseContrast
        let opaque = settings.accessibilityDisplayShouldReduceTransparency || contrast
        blur.isHidden = opaque || !style.blur
        pager.effectIsInteractive = !settings.accessibilityDisplayShouldReduceMotion && !opaque
        effectiveAppearance.performAsCurrentDrawingAppearance {
            let fill = style.color(.background, dark: dark)
            let alpha = opaque ? 1 : fill.alphaComponent * style[.opacity] / 100
            tint.layer?.backgroundColor = fill.withAlphaComponent(alpha).cgColor
            layer?.borderColor = (contrast ? NSColor.labelColor : style.color(.border, dark: dark)).cgColor
            layer?.borderWidth = contrast ? max(1, style[.border]) : style[.border]
            let line = contrast ? NSColor.separatorColor : style.color(.separator, dark: dark)
            divider.layer?.backgroundColor = line.cgColor
            document.separator = line
            document.thickness = contrast ? max(1, style[.separator]) : style[.separator]
            let ink = contrast ? NSColor.labelColor : style.color(.control, dark: dark)
            disclosure.contentTintColor = ink.withAlphaComponent(contrast ? 1 : ink.alphaComponent * 0.70)
            for case let button as NSButton in controls.arrangedSubviews { button.contentTintColor = ink }
            for case let label as NSTextField in controls.arrangedSubviews { label.textColor = ink }
            for case let label as NSTextField in header.arrangedSubviews {
                label.textColor = contrast ? .labelColor : style.color(.code, dark: dark)
            }
            footer.layer?.backgroundColor = NSColor.quaternaryLabelColor.cgColor
            for case let button as NSButton in footer.arrangedSubviews {
                let active = button.state == .on
                button.contentTintColor = contrast ? .labelColor : style.color(.filter, dark: dark)
                button.layer?.backgroundColor = active ? NSColor.tertiaryLabelColor.cgColor : nil
                button.setAccessibilitySelected(active)
            }
        }
        document.needsDisplay = true
        for view in document.subviews { view.needsDisplay = true }
    }

    private func clearControls() {
        for stack in [controls, header, footer] {
            for view in stack.arrangedSubviews { stack.removeArrangedSubview(view); view.removeFromSuperview() }
        }
    }

    func clear() {
        more = nil
        revealSize = nil
        configuration = nil
        laidOutSize = nil
        reusable.removeAll()
        pending.removeAll()
        clearControls()
        document.subviews = []
        headings.removeAll()
        itemSizes.removeAll()
        sizing = nil
        compactRow = nil
        compactHeight = nil
        movingCells.removeAll()
        scroll.contentView.scroll(to: .zero)
    }

    func configure(style: CandidateStyle, expanded: Bool, canExpand: Bool, tab: CandidateTab?,
                   preedit: String, page: Int, last: Bool, conversion: Bool, darkOverride: Bool? = nil) {
        more = nil
        headings.removeAll()
        pending.removeAll(keepingCapacity: true)
        let next = Controls(tab: tab, preedit: preedit, page: page, last: last,
                            conversion: conversion, darkOverride: darkOverride, language: .current)
        let sameStyle = self.style == style && configuration?.language == next.language
        reusable = sameStyle ? document.subviews : []
        guard !sameStyle || self.expanded != expanded || self.canExpand != canExpand || next != configuration else {
            return
        }
        clearControls()
        configuration = next
        self.style = style
        self.expanded = expanded
        self.canExpand = canExpand
        if !sameStyle { fonts = CandidateTypography(style) }
        let override = darkOverride.map { $0 ? CandidateStyle.Appearance.dark : .light } ?? style.appearance
        appearance = switch override {
        case .system: nil
        case .light: NSAppearance(named: .aqua)
        case .dark: NSAppearance(named: .darkAqua)
        }
        if !preedit.isEmpty {
            let field = NSTextField(wrappingLabelWithString: preedit)
            field.lineBreakMode = .byCharWrapping
            field.maximumNumberOfLines = 0
            field.font = fonts.code
            codeWidth = ceil((preedit as NSString).size(withAttributes: [.font: fonts.code]).width) + 4
            field.preferredMaxLayoutWidth = codeWidth
            field.setContentHuggingPriority(.defaultLow, for: .horizontal)
            field.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
            header.addArrangedSubview(field)
        }
        if conversion {
            addControl("delete.left", keyboardString("清空转换内容"), -1)
            addControl("xmark", keyboardString("取消"), 1)
        } else if !expanded && style.mode != .compact && (page > 0 || !last) {
            addControl("chevron.left", keyboardString("上一页"), -1, enabled: page > 0)
            let number = NSTextField(labelWithString: (page + 1).formatted())
            number.font = .monospacedDigitSystemFont(ofSize: style[.controlSize] - 1, weight: .regular)
            number.setAccessibilityLabel(keyboardString("第 \(page + 1) 页"))
            controls.addArrangedSubview(number)
            addControl("chevron.right", keyboardString("下一页"), 1, enabled: !last)
        }
        if !controls.arrangedSubviews.isEmpty {
            pager.frame.size = controls.fittingSize
            let spacer = NSView()
            spacer.setContentHuggingPriority(.init(1), for: .horizontal)
            header.addArrangedSubview(spacer)
            header.addArrangedSubview(pager)
        }
        naturalHeaderWidth = header.arrangedSubviews.isEmpty ? 0 : ceil(header.fittingSize.width)
        if hasFooter {
            let selectedTab = tab
            for (i, tab) in CandidateTab.allCases.enumerated() {
                let title = keyboardString(tab.title)
                let button = NSButton(title: title, target: self, action: #selector(filter(_:)))
                button.isBordered = false
                button.wantsLayer = true
                button.layer?.cornerRadius = 6
                button.setButtonType(.momentaryPushIn)
                button.tag = i
                button.font = .systemFont(ofSize: style[.controlSize], weight: .medium)
                button.lineBreakMode = .byTruncatingTail
                button.toolTip = title
                button.state = selectedTab == tab ? .on : .off
                button.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
                footer.addArrangedSubview(button)
                button.heightAnchor.constraint(equalTo: footer.heightAnchor).isActive = true
            }
        }
        let title = expanded ? keyboardString("收起候选") : keyboardString("展开候选")
        disclosure.image = NSImage(systemSymbolName: expanded ? "chevron.up" : "chevron.down", accessibilityDescription: title)?
            .withSymbolConfiguration(.init(pointSize: style[.controlSize] * 0.65, weight: .bold))
        disclosure.setAccessibilityLabel(title)
        disclosure.toolTip = title
        applyDisplayOptions()
        needsLayout = true
    }

    private func addControl(_ symbol: String, _ title: String, _ direction: Int, enabled: Bool = true) {
        let image = NSImage(systemSymbolName: symbol, accessibilityDescription: title) ?? NSImage()
        let button = NSButton(image: image, target: self, action: #selector(turn(_:)))
        button.bezelStyle = .accessoryBarAction
        button.tag = direction
        button.isEnabled = enabled
        button.toolTip = title
        button.setAccessibilityLabel(title)
        controls.addArrangedSubview(button)
    }

    @objc private func turn(_ sender: NSButton) { pageAction?(sender.tag) }
    @objc private func toggle() { toggleExpanded?() }
    @objc private func filter(_ sender: NSButton) { changeTab?(CandidateTab.allCases[sender.tag]) }
    @objc private func didScroll() {
        guard expanded, offset.y > 0, scroll.documentVisibleRect.maxY >= document.bounds.height - 1,
              let more else { return }
        self.more = nil
        // Rebuild only after the clip view finishes processing its scroll notification.
        Task { @MainActor [weak self] in
            guard let self, expanded, self.more == nil, !document.subviews.isEmpty else { return }
            more()
        }
    }

    func add(_ view: NSView, heading: Bool = false) {
        if heading { headings.insert(pending.count) }
        pending.append(view)
    }

    /// Replace the visible list in one operation, preserving unchanged buttons.
    func finishUpdates() {
        if !pending.elementsEqual(reusable, by: { $0 === $1 }) || pending.isEmpty {
            document.subviews = pending
        }
        itemSizes = pending.map(\.intrinsicContentSize)
        pending.removeAll(keepingCapacity: true)
        reusable.removeAll()
        sizing = nil
        compactRow = nil
        compactHeight = nil
        movingCells.removeAll(keepingCapacity: true)
        laidOutSize = nil
        needsLayout = true
    }

    func addHeading(_ heading: String) {
        let label = NSTextField(labelWithString: heading)
        label.font = fonts.note
        label.textColor = .secondaryLabelColor
        add(label, heading: true)
    }

    func addWord(_ word: Candidate, numbered: Bool = true) -> CandidateButton {
        // Shortcuts follow the rendered list, not the engine's pre-ranking IDs.
        let position = pending.count - headings.count
        let leading = !expanded && style.mode == .vertical && !singleColumn
        let number = numbered && position < 10 ? (position + 1) % 10 : nil
        if pending.count < reusable.count, let button = reusable[pending.count] as? CandidateButton,
           button.word == word, button.number == number {
            button.alignLeading = leading
            add(button)
            return button
        }
        let button = CandidateButton(word: word, number: number, style: style, fonts: fonts)
        button.alignLeading = leading
        add(button)
        return button
    }

    func highlight(_ word: Candidate?) {
        let buttons = document.subviews.compactMap { $0 as? CandidateButton }
        let selected = buttons.first { $0.word == word } ?? buttons.first
        for button in buttons { button.current = button === selected }
    }

    func cycleTab(backward: Bool) -> Bool {
        guard hasFooter, !footer.isHidden, let changeTab else { return false }
        let tabs = CandidateTab.allCases
        let current = tabs.firstIndex { $0 == configuration?.tab } ?? (backward ? 0 : -1)
        changeTab(tabs[(current + (backward ? -1 : 1) + tabs.count) % tabs.count])
        return true
    }

    /// Walk the actual rendered rows. Headings are not selectable, and the
    /// final row of a group may contain fewer candidates than its neighbors.
    func adjacentRow(to current: CandidateButton, backward: Bool) -> CandidateButton? {
        guard expanded else { return nil }
        let cells = document.subviews.compactMap { $0 as? CandidateButton }
        guard let index = cells.firstIndex(of: current) else { return nil }
        let y = current.frame.minY
        let column = cells[..<index].reversed().prefix { $0.frame.minY == y }.count
        let next = backward ? cells.last { $0.frame.minY < y } : cells.first { $0.frame.minY > y }
        guard let next else { return nil }
        let row = cells.filter { $0.frame.minY == next.frame.minY }
        return row[min(column, row.count - 1)]
    }

    func shortcut(_ digit: Int) -> Candidate? {
        for case let button as CandidateButton in document.subviews where button.number == digit {
            return button.word
        }
        return nil
    }

    private func flow(width: CGFloat, disclosure: CGFloat, firstRow: Bool = false) -> CandidateFlow {
        let views = document.subviews
        let items = firstRow ? Array(itemSizes.prefix(Int(style[.columns]))) : itemSizes
        return CandidateFlow(items: items, headings: headings,
                      style: style, expanded: !firstRow && expanded, width: width,
                      singleColumn: singleColumn, disclosure: disclosure) { index, cellWidth in
            (views[index] as? CandidateButton)?.height(for: cellWidth) ?? 0
        }
    }

    private var singleColumn: Bool { !canExpand && configuration?.conversion == false }

    var contentSize: NSSize { fittedSize() }

    func fittedSize(maxWidth: CGFloat = .greatestFiniteMagnitude, matching rowWidth: CGFloat? = nil) -> NSSize {
        let preferred = rowWidth ?? max(naturalHeaderWidth, CandidateFlow.preferredWidth(
            items: itemSizes, headings: headings, style: style,
            singleColumn: singleColumn, disclosure: canExpand && style.mode == .compact ? CandidateStyle.disclosureWidth : 0))
        let width = min(floor(maxWidth), preferred)
        if let field = header.arrangedSubviews.first as? NSTextField {
            let limit = max(1, codeWidth - max(0, naturalHeaderWidth - width))
            if field.preferredMaxLayoutWidth != limit { field.preferredMaxLayoutWidth = limit }
        }
        let arrow = expanded && !hasFooter ? CandidateStyle.disclosureWidth : arrowWidth
        let list: CandidateFlow
        if let sizing, sizing.size.width == width - arrow { list = sizing }
        else {
            list = flow(width: width, disclosure: arrow)
            sizing = list
            if expanded, style.mode == .compact, configuration?.tab == .frequency, headings.isEmpty {
                let row = flow(width: width, disclosure: CandidateStyle.disclosureWidth, firstRow: true)
                compactRow = row
                compactHeight = ceil(headerHeight + row.height(forRows: 1))
            }
        }
        let rows = expanded || style.mode == .vertical ? Int(style[.rows]) : 1
        return NSSize(width: width, height: ceil(headerHeight + list.height(forRows: rows) + footerHeight))
    }

    override func layout() {
        super.layout()
        let target = revealSize ?? bounds.size
        let w = target.width
        let h = target.height
        layer?.cornerRadius = min(style[.corner], min(bounds.width, bounds.height) / 2)
        blur.frame = bounds
        tint.frame = bounds
        canvas.frame = NSRect(x: 0, y: bounds.height - h, width: w, height: h)
        guard laidOutSize != target else { positionFirstRow(); return }
        laidOutSize = target
        movingCells.removeAll(keepingCapacity: true)
        let minimumRow = sizing?.rowHeight ?? style[.rowHeight]
        let top = h >= headerHeight + minimumRow ? headerHeight : 0
        let bottom = h >= top + minimumRow + footerHeight ? footerHeight : 0
        let buttonWidth = CandidateStyle.disclosureWidth
        let arrow = expanded && bottom == 0 ? buttonWidth : arrowWidth
        header.frame = NSRect(x: 0, y: h - top, width: w, height: top)
        header.isHidden = top == 0
        let height = max(0, h - top - bottom)
        scroll.frame = NSRect(x: 0, y: bottom, width: max(0, w - arrow), height: height)
        disclosure.isHidden = !canExpand || (!expanded && arrowWidth == 0)
        disclosure.frame = NSRect(x: max(0, w - buttonWidth), y: 0, width: buttonWidth,
                                  height: bottom > 0 ? bottom : (expanded ? min(height, 32) : height))
        divider.isHidden = arrow == 0
        divider.frame = NSRect(x: max(0, w - arrow), y: 5, width: document.thickness, height: max(0, height - 10))
        footer.isHidden = bottom == 0
        let footerWidth = min(max(0, w - 60), max(302, footer.fittingSize.width))
        if bottom > 0 {
            let maxWidth = footerWidth / CGFloat(CandidateTab.allCases.count) - 5
            let size = style[.controlSize]
            let face = NSFont.systemFont(ofSize: size, weight: .medium)
            for case let button as NSButton in footer.arrangedSubviews {
                let measured = (button.title as NSString).size(withAttributes: [.font: face]).width
                let adjusted = max(9, min(size, floor(size * maxWidth / max(measured, 1))))
                if button.font?.pointSize != adjusted { button.font = .systemFont(ofSize: adjusted, weight: .medium) }
            }
        }
        footer.frame = NSRect(x: (w - footerWidth) / 2, y: 6, width: footerWidth, height: max(0, bottom - 12))
        let list: CandidateFlow
        if let sizing, revealingWidth || sizing.size.width == scroll.frame.width { list = sizing }
        else { list = flow(width: w, disclosure: arrow) }
        document.lines = list.separators
        document.setFrameSize(list.size)
        for (index, view) in document.subviews.enumerated() where index < list.frames.count {
            let frame = list.frames[index]
            if revealSize != nil, let compactRow, index < compactRow.frames.count,
               compactRow.frames[index].minY == compactRow.frames.first?.minY {
                movingCells.append((view, compactRow.frames[index], frame))
            } else if view.frame != frame {
                view.frame = frame
            }
        }
        positionFirstRow()
        // Keep the overlay scrollbar off the click target on compact rows.
        scroll.verticalLineScroll = list.rowHeight
        scroll.hasVerticalScroller = (expanded || style.mode == .vertical) && list.size.height > height
    }

    // Use the visible height in both directions. The preview and IMK now
    // follow the same path even after a reversal between display refreshes.
    private func positionFirstRow() {
        guard !movingCells.isEmpty, let revealSize, let compactHeight else { return }
        let distance = revealSize.height - compactHeight
        let progress = distance > 0 ? min(1, max(0, (bounds.height - compactHeight) / distance)) : 1
        for cell in movingCells {
            var frame = cell.grid
            frame.origin.x = cell.row.minX + (cell.grid.minX - cell.row.minX) * progress
            frame.size.width = cell.row.width + (cell.grid.width - cell.row.width) * progress
            if cell.view.frame != frame { cell.view.frame = frame }
        }
    }

    func reveal(_ button: CandidateButton?) {
        guard let button else { return }
        let viewport = scroll.contentView.bounds.size
        var frame = button.frame
        if frame.width > viewport.width { frame.size.width = viewport.width }
        if frame.height > viewport.height { frame.origin.y = frame.midY - viewport.height / 2; frame.size.height = viewport.height }
        document.scrollToVisible(frame.insetBy(dx: -min(inset, max(0, (viewport.width - frame.width) / 2)),
                                               dy: -min(inset, max(0, (viewport.height - frame.height) / 2))))
    }

    func restoreOffset(_ offset: NSPoint) {
        scroll.contentView.scroll(to: scroll.contentView.constrainBoundsRect(
            NSRect(origin: offset, size: scroll.contentView.bounds.size)).origin)
        scroll.reflectScrolledClipView(scroll.contentView)
    }
}
