// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import KeyboardCore

@MainActor
final class CandidateButton: NSButton {
    let word: Candidate
    private let number: Int?
    private let note: String
    var current = false {
        didSet { if oldValue != current { updateTitle() } }
    }

    init(word: Candidate, number: Int?, showComment: Bool) {
        self.word = word
        self.number = number
        note = showComment ? word.comment : ""
        super.init(frame: .zero)
        isBordered = false
        focusRingType = .none
        setButtonType(.momentaryPushIn)
        setAccessibilityLabel(word.text)
        var hints = [String]()
        if let number { hints.append(String(localized: "数字键 \(number)")) }
        if !note.isEmpty { hints.append(note) }
        if !hints.isEmpty { setAccessibilityHelp(hints.formatted(.list(type: .and))) }
        toolTip = note.isEmpty ? word.text : [word.text, note].joined(separator: "\n")
        updateTitle()
    }

    required init?(coder: NSCoder) { fatalError() }

    private static let selectionText = NSColor(name: nil) { appearance in
        var useBlack = false
        appearance.performAsCurrentDrawingAppearance {
            useBlack = KeyboardContrast.useBlack(on: NSColor.selectedContentBackgroundColor.cgColor)
        }
        return useBlack ? .black : .white
    }

    private func updateTitle() {
        let label = NSMutableAttributedString()
        let secondary = current ? Self.selectionText : NSColor.labelColor.withAlphaComponent(0.75)
        if let number {
            label.append(NSAttributedString(string: "\(number)  ", attributes: [
                .font: NSFont.monospacedDigitSystemFont(ofSize: 11.5, weight: .medium), .foregroundColor: secondary
            ]))
        }
        label.append(NSAttributedString(string: word.text, attributes: [
            .font: NSFont.systemFont(ofSize: 16, weight: .medium),
            .foregroundColor: current ? Self.selectionText : NSColor.labelColor
        ]))
        if !note.isEmpty {
            label.append(NSAttributedString(string: "  " + note, attributes: [
                .font: NSFont.systemFont(ofSize: 12), .foregroundColor: secondary
            ]))
        }
        attributedTitle = label
        setAccessibilitySelected(current)
        needsDisplay = true
    }

    override var intrinsicContentSize: NSSize {
        let size = attributedTitle.size()
        return NSSize(width: max(61, ceil(size.width) + 16), height: max(27, ceil(size.height) + 6))
    }

    override func draw(_ dirtyRect: NSRect) {
        if current || isHighlighted {
            let path = NSBezierPath(roundedRect: bounds, xRadius: 10, yRadius: 10)
            (current ? NSColor.selectedContentBackgroundColor : NSColor.quaternaryLabelColor).setFill()
            path.fill()
            if current && NSWorkspace.shared.accessibilityDisplayShouldDifferentiateWithoutColor {
                Self.selectionText.setStroke()
                NSBezierPath(roundedRect: bounds.insetBy(dx: 2, dy: 2), xRadius: 8, yRadius: 8).stroke()
            }
        }
        super.draw(dirtyRect)
    }
}
