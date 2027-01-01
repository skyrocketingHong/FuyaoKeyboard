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
    let component: Bool
    private let wordLabel: NSAttributedString
    private let numberLabel: NSAttributedString?
    private let noteLabel: NSAttributedString?
    private let style: CandidateStyle
    private let metrics: NSSize
    private let wordSize: NSSize
    private let numberWidth: CGFloat
    private static let options: NSString.DrawingOptions = [.usesLineFragmentOrigin, .usesFontLeading]
    private var hovered = false
    var alignLeading = false {
        didSet { if alignLeading != oldValue { needsDisplay = true } }
    }
    var current = false {
        didSet {
            if current != oldValue { setAccessibilitySelected(current); needsDisplay = true }
        }
    }

    init(word: Candidate, number: Int?, style: CandidateStyle, fonts: CandidateTypography,
         component: Bool = false) {
        self.word = word
        self.component = component
        self.number = number
        self.style = style
        let note: String
        if component, let reading = word.text.applyingTransform(.mandarinToLatin, reverse: false), reading != word.text {
            note = reading
        } else {
            note = style.showComments ? word.comment : ""
        }
        let paragraph = NSMutableParagraphStyle()
        paragraph.lineBreakMode = .byCharWrapping
        wordLabel = NSAttributedString(string: word.text, attributes: [.font: fonts.word, .paragraphStyle: paragraph])
        numberLabel = style.showNumbers ? number.map {
            NSAttributedString(string: String($0), attributes: [.font: fonts.number])
        } : nil
        noteLabel = note.isEmpty ? nil : NSAttributedString(string: note, attributes: [.font: fonts.note])
        let sizes = [numberLabel, wordLabel, noteLabel].compactMap { $0?.size() }
        wordSize = wordLabel.size()
        numberWidth = numberLabel.map { $0.size().width + style[.numberGap] } ?? 0
        metrics = NSSize(width: (sizes.reduce(0) { $0 + $1.width } + CGFloat(sizes.count - 1) * style[.numberGap]).rounded(),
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

    /// Width is constrained only at the screen edge or inside an already-open grid.
    /// A note can move to the tooltip. A candidate must remain readable in full.
    private func wordBounds(for width: CGFloat) -> NSSize {
        let room = max(1, width - numberWidth - 2)
        guard wordSize.width > room else { return wordSize }
        let rect = wordLabel.boundingRect(with: NSSize(width: room, height: .greatestFiniteMagnitude),
                                          options: Self.options)
        return NSSize(width: room, height: ceil(rect.height))
    }

    func height(for width: CGFloat) -> CGFloat {
        max(metrics.height, wordBounds(for: width).height) + 2
    }

    // AppKit asks for this on a secondary click. Do not construct hundreds
    // of menus on the input event thread just to display a filtered page.
    var forgetAction: Selector?

    override func menu(for event: NSEvent) -> NSMenu? {
        guard let target, let forgetAction, !word.isConversion else { return nil }
        let menu = NSMenu()
        let forget = menu.addItem(withTitle: keyboardString("忘记此词"), action: forgetAction, keyEquivalent: "")
        forget.target = target
        forget.representedObject = word
        return menu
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
        let selected = current ? style.color(.selection, dark: dark) : .clear
        let highContrast: NSColor = current && KeyboardContrast.useBlack(on: selected.cgColor) ? .black : .white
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
        let gap = style[.numberGap]
        let wordBounds = wordBounds(for: bounds.width)
        let showNote = noteLabel != nil && metrics.width + 2 <= bounds.width
        let natural = showNote ? metrics.width : numberWidth + wordBounds.width
        let opticalInset: CGFloat = style.mode == .compact && numberLabel != nil ? 1.5 : 0
        let centered = max(1, (bounds.width - natural) / 2 - opticalInset)
        let indent = numberLabel == nil && style.showNumbers ? style[.numberSize] + gap : 0
        var x = alignLeading ? min(centered, max(3, style[.padding] - 2) + indent) : centered
        func draw(_ label: NSAttributedString?, ink: CandidateStyle.Ink, selection: CandidateStyle.Ink) {
            guard let label else { return }
            let color = contrast ? (current ? highContrast : .labelColor)
                : style.color(current ? selection : ink, dark: dark)
            let text = NSMutableAttributedString(attributedString: label)
            text.addAttribute(.foregroundColor, value: color, range: NSRange(location: 0, length: text.length))
            let size = label === wordLabel ? wordBounds : text.size()
            let origin = NSPoint(x: x, y: (bounds.height - size.height) / 2)
            if label === wordLabel && wordSize.width > size.width {
                text.draw(with: NSRect(origin: origin, size: size), options: Self.options)
            } else {
                text.draw(at: origin)
            }
            x += size.width + gap
        }
        draw(numberLabel, ink: .number, selection: .selectedNumber)
        draw(wordLabel, ink: .text, selection: .selectedText)
        if showNote, let noteLabel {
            if component { x = max(x, bounds.width - noteLabel.size().width - max(6, style[.padding])) }
            draw(noteLabel, ink: .comment, selection: .selectedText)
        }
    }
}
