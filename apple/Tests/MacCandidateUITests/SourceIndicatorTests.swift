// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import Testing
@testable import MacCandidateUI

private let displays = [
    (frame: CGRect(x: 0, y: 0, width: 1440, height: 900),
     visible: CGRect(x: 0, y: 64, width: 1440, height: 812)),
    (frame: CGRect(x: -1280, y: 100, width: 1280, height: 800),
     visible: CGRect(x: -1220, y: 100, width: 1220, height: 776))
]

@Test func sourceIndicatorFollowsTheRequestedDisplayAndAvoidsTheCaret() throws {
    let size = CGSize(width: 120, height: 36)
    let point = CGPoint(x: -1260, y: 888)
    let caret = CGRect(x: 656, y: 640, width: 0, height: 22)
    func placed(_ position: SourceIndicatorPosition, _ rect: CGRect?) throws -> CGRect {
        try #require(position.frame(fitting: size, pointer: point, caret: rect, screens: displays))
    }
    let top = try placed(.top, caret)
    let bottom = try placed(.bottom, caret)
    #expect(top.midX == displays[1].visible.midX && top.minY > bottom.maxY)
    #expect(bottom.midX == top.midX)
    let above = try placed(.caret, caret)
    #expect(displays[0].visible.contains(above) && above.minY > caret.maxY)
    let high = caret.offsetBy(dx: 0, dy: 210)
    let below = try placed(.caret, high)
    #expect(displays[0].visible.contains(below) && below.maxY < high.minY)
    let pointer = try placed(.pointer, nil)
    #expect(displays[1].visible.contains(pointer))
    for invalid in [nil, .zero, .infinite, caret.offsetBy(dx: 4000, dy: 0)] as [CGRect?] {
        let fallback = try placed(.caret, invalid)
        #expect(fallback == pointer)
    }
}

@Test func sourceIndicatorFitsAtScreenCornersAndOnTinyDisplays() throws {
    for display in displays {
        let visible = display.visible
        for x in [visible.minX + 1, visible.maxX - 1] {
            for y in [visible.minY + 1, visible.maxY - 1] {
                let point = CGPoint(x: x, y: y)
                let panel = try #require(SourceIndicatorPosition.pointer.frame(
                    fitting: CGSize(width: 210, height: 36), pointer: point, caret: nil, screens: displays))
                #expect(visible.contains(panel) && !panel.contains(point))
            }
        }
    }
    let tiny = CGRect(x: 0, y: 0, width: 100, height: 30)
    for position in SourceIndicatorPosition.allCases {
        let size = CGSize(width: 240, height: 36)
        let frame = try #require(position.frame(fitting: size, pointer: .zero, caret: nil, screens: [(tiny, tiny)]))
        #expect(tiny.contains(frame) && !frame.isEmpty)
        #expect(position.frame(fitting: size, pointer: .zero, caret: nil, screens: []) == nil)
    }
}

@MainActor @Test func sourceIndicatorBadgeReusesItsViewsAndFallsBackToTheGlyph() throws {
    let text = SourceIndicatorContent(title: "ABC", glyph: "ABC", icon: nil, locked: false, capsLock: false)
    let badge = SourceIndicatorBadge(content: text, style: .compact)
    let compact = badge.intrinsicContentSize
    let material = try #require(badge.subviews.compactMap { $0 as? NSVisualEffectView }.first)
    #expect(material.blendingMode == .withinWindow)
    badge.update(content: text, style: .icon)
    #expect(badge.intrinsicContentSize == compact)
    #expect(badge.accessibilityLabel() == "ABC")
    let symbol = try #require(NSImage(systemSymbolName: "keyboard", accessibilityDescription: nil))
    let longTitle = String(repeating: "输入源", count: 32)
    let icon = SourceIndicatorContent(title: longTitle, glyph: "中", icon: symbol, locked: true, capsLock: true)
    badge.update(content: icon, style: .detailed)
    badge.frame.size = badge.intrinsicContentSize
    badge.layoutSubtreeIfNeeded()
    #expect(badge.bounds.width > compact.width && badge.bounds.width < 320)
    #expect(badge.bounds.height == compact.height)
    #expect(badge.accessibilityLabel()?.contains(longTitle) == true)
    badge.update(content: text, style: .compact)
    #expect(badge.intrinsicContentSize == compact)
    #expect(badge.accessibilityLabel() == "ABC")
    #expect(badge.subviews.contains(material))
}
