// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import KeyboardCore

/// Resolve the four fonts once per presentation, not for each word in the grid.
@MainActor
struct CandidateTypography {
    let word: NSFont
    let number: NSFont
    let note: NSFont
    let code: NSFont

    init(_ style: CandidateStyle) {
        let fonts = CandidateFonts(names: style.fontNames)
        word = fonts.font(size: style[.wordSize], weight: style.weight.value)
        number = fonts.font(size: style[.numberSize], weight: .medium, monospacedDigits: true)
        note = fonts.font(size: style[.noteSize], weight: .regular)
        code = fonts.font(size: style[.codeSize], weight: .regular)
    }
}

@MainActor
final class CandidateButton: NSButton {
    let word: Candidate
    let number: Int?
    private let wordLabel: NSAttributedString
    private let numberLabel: NSAttributedString?
    private let noteLabel: NSAttributedString?
    private let style: CandidateStyle
    private let metrics: NSSize
    private var hovered = false
    var current = false {
        didSet {
            if current != oldValue { setAccessibilitySelected(current); needsDisplay = true }
        }
    }

    init(word: Candidate, number: Int?, style: CandidateStyle, fonts: CandidateTypography) {
        self.word = word
        self.number = number
        self.style = style
        let note = style.showComments ? word.comment : ""
        wordLabel = NSAttributedString(string: word.text, attributes: [.font: fonts.word])
        numberLabel = style.showNumbers ? number.map {
            NSAttributedString(string: String($0), attributes: [.font: fonts.number])
        } : nil
        noteLabel = note.isEmpty ? nil : NSAttributedString(string: note, attributes: [.font: fonts.note])
        let sizes = [numberLabel, wordLabel, noteLabel].compactMap { $0?.size() }
        metrics = NSSize(width: ceil(sizes.reduce(0) { $0 + $1.width } + CGFloat(sizes.count - 1) * style[.numberGap]),
                         height: ceil(sizes.map(\.height).max() ?? 0))
        super.init(frame: .zero)
        isBordered = false
        focusRingType = .none
        title = ""
        setButtonType(.momentaryPushIn)
        setAccessibilityLabel(word.text)
        var hints = [String]()
        if let number { hints.append(keyboardString("数字键 \(number)")) }
        if !note.isEmpty { hints.append(note) }
        if !hints.isEmpty { setAccessibilityHelp(hints.formatted(.list(type: .and))) }
        toolTip = note.isEmpty ? word.text : [word.text, note].joined(separator: "\n")
    }

    required init?(coder: NSCoder) { fatalError() }

    override var intrinsicContentSize: NSSize {
        NSSize(width: max(22, metrics.width + style[.padding] * 2), height: metrics.height + 2)
    }

    override func updateTrackingAreas() {
        super.updateTrackingAreas()
        for area in trackingAreas where area.owner === self { removeTrackingArea(area) }
        addTrackingArea(NSTrackingArea(rect: .zero, options: [.mouseEnteredAndExited, .activeAlways, .inVisibleRect],
                                       owner: self, userInfo: nil))
    }
    override func mouseEntered(with event: NSEvent) { hovered = true; needsDisplay = true }
    override func mouseExited(with event: NSEvent) { hovered = false; needsDisplay = true }

    override func draw(_ dirtyRect: NSRect) {
        let dark = effectiveAppearance.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua
        let contrast = NSWorkspace.shared.accessibilityDisplayShouldIncreaseContrast
        let selected = style.color(.selection, dark: dark)
        let highContrast: NSColor = KeyboardContrast.useBlack(on: selected.cgColor) ? .black : .white
        if current || isHighlighted || hovered {
            let radius = min(style[.highlightCorner], min(bounds.width, bounds.height) / 2)
            let path = NSBezierPath(roundedRect: bounds, xRadius: radius, yRadius: radius)
            (current ? selected : style.color(.hover, dark: dark)).setFill()
            path.fill()
            if current && (contrast || NSWorkspace.shared.accessibilityDisplayShouldDifferentiateWithoutColor) {
                highContrast.setStroke()
                let inner = max(0, radius - 1.5)
                NSBezierPath(roundedRect: bounds.insetBy(dx: 1.5, dy: 1.5), xRadius: inner, yRadius: inner).stroke()
            }
        }
        // Drop an optional note before truncating a word. Keep the number and
        // the full accessibility label, tooltip and selection target intact.
        let gap = style[.numberGap]
        let numberWidth = numberLabel.map { $0.size().width + gap } ?? 0
        let natural = numberWidth + wordLabel.size().width
        let padding = min(style[.padding], max(1, (bounds.width - natural) / 2))
        let available = max(0, bounds.width - 2 * padding)
        let showNote = metrics.width <= available
        var x = max(padding, (bounds.width - (showNote ? metrics.width : natural)) / 2)
        func draw(_ label: NSAttributedString?, ink: CandidateStyle.Ink, selection: CandidateStyle.Ink) {
            guard let label else { return }
            let color = contrast ? (current ? highContrast : .labelColor)
                : style.color(current ? selection : ink, dark: dark)
            let text = NSMutableAttributedString(attributedString: label)
            text.addAttribute(.foregroundColor, value: color, range: NSRange(location: 0, length: text.length))
            let size = text.size()
            let width = min(size.width, max(0, bounds.width - padding - x))
            guard width > 0 else { return }
            let origin = NSPoint(x: x, y: (bounds.height - size.height) / 2)
            if width >= size.width {
                text.draw(at: origin)
            } else {
                let paragraph = NSMutableParagraphStyle()
                paragraph.lineBreakMode = .byTruncatingTail
                text.addAttribute(.paragraphStyle, value: paragraph, range: NSRange(location: 0, length: text.length))
                text.draw(in: NSRect(origin: origin, size: NSSize(width: width, height: ceil(size.height))))
            }
            x += size.width + gap
        }
        draw(numberLabel, ink: .number, selection: .selectedNumber)
        draw(wordLabel, ink: .text, selection: .selectedText)
        if showNote { draw(noteLabel, ink: .comment, selection: .selectedText) }
    }
}
