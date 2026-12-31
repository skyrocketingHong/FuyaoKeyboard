// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import KeyboardCore
import Testing
@testable import MacCandidateUI

@Test func inlineAnchorSurvivesChangingClientMeasurements() {
    let screens = [CGRect(x: 0, y: 0, width: 1440, height: 900),
                   CGRect(x: -1440, y: 0, width: 1440, height: 900)]
    let first = CGRect(x: 510, y: 700, width: 0, height: 22)
    for next in [CGRect(x: 526, y: 701, width: 0, height: 22),
                 CGRect(x: 578, y: 699, width: -45, height: 22)] {
        #expect(CandidateLayout.compositionAnchor(start: next, insertion: next, previous: first, screens: screens) == first)
    }
    for next in [first.offsetBy(dx: -350, dy: -25), first.offsetBy(dx: -1440, dy: 0)] {
        #expect(CandidateLayout.compositionAnchor(start: first, insertion: next, previous: first, screens: screens) == next)
        let later = next.offsetBy(dx: 48, dy: 1)
        #expect(CandidateLayout.compositionAnchor(start: first, insertion: later, previous: next, screens: screens) == next)
        #expect(CandidateLayout.compositionAnchor(start: first, insertion: later, previous: nil, screens: screens) == later)
    }
    #expect(CandidateLayout.compositionAnchor(start: nil, insertion: nil, previous: first, screens: screens) == first)
    #expect(CandidateLayout.compositionAnchor(start: nil, insertion: .zero, previous: first, screens: screens) == first)
    #expect(CandidateLayout.compositionAnchor(start: first, insertion: nil, previous: first.offsetBy(dx: -1440, dy: 0),
                                              screens: [screens[0]]) == first)
}

@Test func fixedColumnCountSurvivesMovingTheDisclosureIntoTheFooter() {
    var style = CandidateStyle()
    style[.width] = 160
    style[.columns] = 12
    style[.wordSize] = 28
    let items = Array(repeating: CGSize(width: 40, height: 32), count: 13)
    for width in [style.windowWidth, 357] {
        let folded = CandidateFlow(items: items, headings: [], style: style, expanded: false,
                                   width: width, disclosure: CandidateStyle.disclosureWidth)
        let grid = CandidateFlow(items: items, headings: [], style: style, expanded: true, width: width)
        #expect(grid.frames.map(\.minY) == folded.frames.map(\.minY))
        if width == style.windowWidth {
            #expect(grid.frames[11].minY == grid.frames[0].minY)
            #expect(grid.frames[12].minY > grid.frames[0].minY)
        }
    }
}

@Test func fixedCellsKeepLongPhrasesAndHeadersInsideTheViewport() {
    var style = CandidateStyle()
    style[.columns] = 4
    let items = [52, 500, 32, 17, 20, 60, 42, 70].map { CGSize(width: $0, height: 21) }
    for expanded in [false, true] {
        let flow = CandidateFlow(items: items, headings: [], style: style, expanded: expanded, width: 380)
        #expect(flow.size.width == 380)
        #expect(flow.frames.prefix(4).allSatisfy { $0.minY == flow.frames[0].minY })
        #expect(flow.frames[4].minY == flow.frames[0].minY + flow.rowHeight)
        #expect(flow.frames.allSatisfy { $0.maxX <= flow.size.width && $0.width == flow.frames[0].width })
    }
    let grouped = CandidateFlow(items: items, headings: [0, 3], style: style, expanded: true, width: 410)
    #expect(grouped.frames[0].width == grouped.frames[3].width)
    #expect(grouped.frames[3].minY > grouped.frames[2].minY)
    #expect(grouped.frames[4].minY > grouped.frames[3].minY)
    #expect(grouped.frames[4].minX == grouped.frames[1].minX)
}

@MainActor @Test func mixedCandidatesKeepDisplayNumbersAndOriginalIDs() throws {
    let view = CandidateView(preview: true)
    let words = zip([0, 1, -1000, -1001, -1002, 2, 3], ["是的", "似的", "式的", "市的", "时的", "使得", "砀"])
        .map { Candidate(index: $0, text: $1) }
    for mode in CandidateStyle.Mode.allCases {
        var style = CandidateStyle()
        style.mode = mode
        style[.width] = 420
        for expanded in [false, true] {
            view.configure(style: style, expanded: expanded, canExpand: true, tab: .frequency,
                           preedit: "", page: 0, last: true, conversion: false)
            var buttons = [CandidateButton]()
            for (i, word) in words.enumerated() {
                if expanded && i == 3 { view.addHeading("分组") }
                buttons.append(view.addWord(word))
            }
            view.finishUpdates()
            #expect(view.contentSize.width == 420)
            #expect(buttons.compactMap(\.number) == Array(1...7))
            #expect(view.shortcut(3)?.index == -1000)
            #expect(view.shortcut(6)?.index == 2)
            #expect(view.shortcut(8) == nil)
        }
    }
    view.configure(style: CandidateStyle(), expanded: false, canExpand: false, tab: nil,
                   preedit: "", page: 0, last: true, conversion: false)
    #expect(view.addWord(words[0], numbered: false).number == nil)
    view.finishUpdates()
    #expect(view.shortcut(1) == nil)
}

@MainActor @Test func tenthShortcutAndFilteredOrderTrackTheLatestRender() {
    let view = CandidateView(preview: true)
    let words = (0..<12).map { Candidate(index: $0, text: String($0)) }
    for list in [words, Array(words.reversed()), Array(words.suffix(3))] {
        view.configure(style: CandidateStyle(), expanded: true, canExpand: true, tab: .frequency,
                       preedit: "", page: 0, last: true, conversion: false)
        let buttons = list.map { view.addWord($0) }
        view.finishUpdates()
        #expect(view.shortcut(1) == list[0])
        #expect(view.shortcut(0) == list.dropFirst(9).first)
        #expect(buttons.dropFirst(10).allSatisfy { $0.number == nil })
    }
}

@Test func legacyGridWidthIsUsedOnlyWhenRowWidthIsUnspecified() throws {
    var object = try #require(JSONSerialization.jsonObject(with: CandidateStyle().encoded) as? [String: Any])
    object["sizes"] = ["expandedWidth": 522]
    let fallback = CandidateStyle.load(try JSONSerialization.data(withJSONObject: object))
    #expect(fallback[.width] == 522)
    object["sizes"] = ["width": 375, "expandedWidth": 522]
    let custom = CandidateStyle.load(try JSONSerialization.data(withJSONObject: object))
    #expect(custom[.width] == 375)
}
