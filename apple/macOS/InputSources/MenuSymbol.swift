// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import KeyboardCore

@MainActor
enum MenuSymbol {
    static func image(_ name: String) -> NSImage? {
        let custom = name == "keyboard.lock" || name == "keyboard.lock.fill"
        let glyph = custom ? NSImage(named: name) : NSImage(systemSymbolName: name, accessibilityDescription: nil)
        let symbol = glyph ?? NSImage(systemSymbolName: custom ? "lock" : "keyboard", accessibilityDescription: nil)
        let result = symbol?.withSymbolConfiguration(.init(pointSize: 14, weight: .medium)) ?? symbol
        result?.isTemplate = true
        return result
    }

    static func mode(_ mode: InputMode) -> String {
        switch mode {
        case .traditional: "keyboard"
        case .smart: "brain"
        case .hybrid: "square.3.layers.3d"
        case .apple: "apple.intelligence"
        }
    }

    static func filter(_ filter: CandidateFilter) -> String {
        switch filter {
        case .all: "rectangle.grid.2x2"
        case .han: "character.book.closed"
        case .radical: "square.split.2x1"
        case .strokes: "pencil.tip"
        case .emoji: "face.smiling"
        }
    }
}
