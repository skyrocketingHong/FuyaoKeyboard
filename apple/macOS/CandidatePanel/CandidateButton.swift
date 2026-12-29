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

    private func updateTitle() {
        let label = NSMutableAttributedString()
        let secondary: NSColor = current ? .alternateSelectedControlTextColor : .secondaryLabelColor
        if let number {
            label.append(NSAttributedString(string: "\(number)  ", attributes: [
                .font: NSFont.monospacedDigitSystemFont(ofSize: 12, weight: .medium), .foregroundColor: secondary
            ]))
        }
        label.append(NSAttributedString(string: word.text, attributes: [
            .font: NSFont.systemFont(ofSize: 17, weight: .medium),
            .foregroundColor: current ? NSColor.alternateSelectedControlTextColor : .labelColor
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
        return NSSize(width: max(36, ceil(size.width) + 18), height: max(30, ceil(size.height) + 8))
    }

    override func draw(_ dirtyRect: NSRect) {
        if current || isHighlighted {
            let path = NSBezierPath(roundedRect: bounds, xRadius: 10, yRadius: 10)
            (current ? NSColor.selectedContentBackgroundColor : NSColor.quaternaryLabelColor).setFill()
            path.fill()
        }
        super.draw(dirtyRect)
    }
}
