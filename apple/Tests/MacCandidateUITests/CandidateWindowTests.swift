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

@Test func fixedWordCountKeepsLongPhrasesAndHeadersInsideTheViewport() {
    var style = CandidateStyle()
    style[.columns] = 4
    let items = [52, 500, 32, 17, 20, 60, 42, 70].map { CGSize(width: $0, height: 21) }
    for expanded in [false, true] {
        let flow = CandidateFlow(items: items, headings: [], style: style, expanded: expanded, width: 380)
        #expect(flow.size.width == 380)
        #expect(flow.frames.prefix(4).allSatisfy { $0.minY == flow.frames[0].minY })
        #expect(flow.frames[4].minY == flow.frames[0].minY + flow.rowHeight)
        #expect(flow.frames.allSatisfy { $0.maxX <= flow.size.width && $0.width >= style.minimumCellWidth })
        #expect(flow.frames[1].width > flow.frames[0].width)
        #expect(flow.frames[1].maxX < flow.frames[2].minX)
    }
    let grouped = CandidateFlow(items: items, headings: [0, 3], style: style, expanded: true, width: 410)
    #expect(grouped.frames[0].width == grouped.frames[3].width)
    #expect(grouped.frames[3].minY > grouped.frames[2].minY)
    #expect(grouped.frames[4].midY == grouped.frames[3].midY)
    #expect(grouped.frames[3].maxX < grouped.frames[4].minX)
    #expect(grouped.frames[1].midY == grouped.frames[0].midY)
    #expect(grouped.groupWidth == 28)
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

@MainActor @Test func compactRowUsesNativeTextMetricsAndFitsLongWords() throws {
    let view = CandidateView()
    let style = CandidateStyle()
    let words = ["多少啊", "打算", "大事", "大师", "大赛", "大叔"]
    func display(_ list: [String], code: String = "") -> [CandidateButton] {
        view.configure(style: style, expanded: false, canExpand: true, tab: .frequency,
                       preedit: code, page: 0, last: false, conversion: false)
        let buttons = list.enumerated().map { view.addWord(Candidate(index: $0.offset, text: $0.element)) }
        view.finishUpdates()
        view.frame.size = view.contentSize
        view.layoutSubtreeIfNeeded()
        return buttons
    }
    let effect = try #require(view.subviews.compactMap { $0 as? NSVisualEffectView }.first)
    #expect(effect.blendingMode == .behindWindow && effect.material == .menu && effect.state == .active)
    #expect(style.blur && style[.opacity] <= 20)
    let sample = display(words)
    #expect(view.contentSize == NSSize(width: 398, height: 29))
    #expect(abs(sample[0].frame.width - 68) <= 1)
    #expect(abs(sample[1].frame.minX - sample[0].frame.minX - 72) <= 1)
    #expect(abs(sample[2].frame.minX - sample[1].frame.minX - 56) <= 1)
    let long = "我们今天下午一起去开会讨论方案"
    let buttons = display([long] + words.dropFirst())
    #expect(view.contentSize.width > style.windowWidth + 120)
    #expect(buttons[0].frame.width >= buttons[0].intrinsicContentSize.width)
    #expect(buttons[5].frame.maxX <= view.contentSize.width - CandidateStyle.disclosureWidth)
    #expect(view.shortcut(1)?.text == long)
    _ = display(words, code: String(repeating: "abcdef", count: 24))
    #expect(view.contentSize.width > 800)
}

@MainActor @Test func longRowsWrapAtTheScreenEdgeAndKeepTheirWidthOnExpansion() {
    let view = CandidateView(preview: true)
    let style = CandidateStyle()
    let long = String(repeating: "今天下午会下雨", count: 7)
    let labels = [long, "打算", "大事", "大师", "大赛", "大叔"]
    func populate(expanded: Bool, code: String = "") -> [CandidateButton] {
        view.configure(style: style, expanded: expanded, canExpand: true, tab: .frequency,
                       preedit: code, page: 0, last: true, conversion: false)
        let list = expanded ? labels + [String(repeating: long, count: 2)] : labels
        let controls = list.enumerated().map { view.addWord(Candidate(index: $0.offset, text: $0.element)) }
        view.finishUpdates()
        return controls
    }
    let row = populate(expanded: false)
    let size = view.fittedSize(maxWidth: 560)
    view.frame.size = size
    view.layoutSubtreeIfNeeded()
    #expect(size.width == 560 && size.height > 29)
    #expect(row[0].frame.height >= row[0].height(for: row[0].frame.width))
    #expect(row[0].frame.maxX <= row[1].frame.minX)
    #expect(row[5].frame.maxX <= 560 - CandidateStyle.disclosureWidth)
    #expect(row[0].toolTip == long)
    let grid = populate(expanded: true)
    let expanded = view.fittedSize(maxWidth: 1200, matching: size.width)
    view.frame.size = expanded
    view.layoutSubtreeIfNeeded()
    #expect(expanded.width == size.width)
    #expect(grid[6].frame.minY > grid[0].frame.maxY)
    #expect(grid[6].frame.height >= grid[6].height(for: grid[6].frame.width))
    #expect(view.shortcut(1)?.text == long)
    _ = populate(expanded: false, code: String(repeating: "ab", count: 120))
    let withHeader = view.fittedSize(maxWidth: 560)
    #expect(withHeader.width == 560 && withHeader.height > size.height + 30)
}

@Test func resizeIsNonlinearAnchoredAndRetargetableOnEitherDisplay() {
    for screen in [CGRect(x: 0, y: 0, width: 1200, height: 900), CGRect(x: -1200, y: 0, width: 1200, height: 900)] {
        for x in [100, 784, 1170] {
            let caret = CGRect(x: screen.minX + CGFloat(x), y: 720, width: 0, height: 20)
            let limit = CandidateLayout.widthLimit(base: 398, at: caret, in: screen)
            let base = CandidateLayout.frame(fitting: CGSize(width: 398, height: 29), at: caret, in: screen)
            let end = CandidateLayout.frame(fitting: CGSize(width: limit, height: 29), at: caret, in: screen)
            #expect(end.minX == base.minX && end.maxX <= screen.maxX - 4)
            let motion = CandidateTransition(from: base, to: end, caret: caret, begin: 0, duration: 0.2)
            let middle = motion.frame(at: 0.1)
            #expect(middle.minX == base.minX && middle.maxY == base.maxY)
            #expect(middle.width >= (end.width + base.width) / 2)
            #expect(motion.frame(at: 0.2) == end)
            let reverse = CandidateTransition(from: middle, to: base, caret: caret, begin: 0.1, duration: 0.2)
            #expect(reverse.frame(at: 0.1) == middle)
            #expect(reverse.frame(at: 0.31) == base)
        }
    }
}

@Test func visibilityCanReverseWithoutFlashingAndReducedMotionFinishesImmediately() {
    let opening = CandidateFade(start: 0, showing: true, begin: 0, duration: 0.1)
    #expect(opening.opacity(at: 0.05) == 0.75)
    #expect(opening.opacity(at: 0.1) == 1)
    let closing = CandidateFade(start: 1, showing: false, begin: 0, duration: 0.08)
    #expect(closing.opacity(at: 0.04) == 0.75)
    #expect(closing.opacity(at: 0.08) == 0)
    let again = CandidateFade(start: closing.opacity(at: 0.04), showing: true, begin: 0.04, duration: 0.1)
    #expect(again.opacity(at: 0.04) == closing.opacity(at: 0.04))
    #expect(again.opacity(at: 0.15) == 1)
    #expect(CandidateFade(start: 0.5, showing: false, begin: 1, duration: 0).opacity(at: 1) == 0)
}

@MainActor @Test func suggestionsHugTheirTextAndLongCandidatesLeaveShortWordsIntact() {
    let view = CandidateView(preview: true)
    var style = CandidateStyle()
    for mode in CandidateStyle.Mode.allCases {
        style.mode = mode
        view.configure(style: style, expanded: false, canExpand: false, tab: nil, preedit: "",
                       page: 0, last: true, conversion: false)
        let suggestion = view.addWord(Candidate(index: -1, text: "了"), numbered: false)
        view.finishUpdates()
        #expect(view.contentSize.width == 46)
        #expect(!suggestion.alignLeading && view.shortcut(1) == nil)
    }
    style.mode = .compact
    view.configure(style: style, expanded: true, canExpand: true, tab: .frequency, preedit: "",
                   page: 0, last: true, conversion: false)
    let words = ["请问今天下午三点可以一起讨论这个方案吗", "打算", "大事", "大师", "大赛", "大叔"]
    let cells = words.enumerated().map { view.addWord(Candidate(index: $0.offset, text: $0.element)) }
    view.finishUpdates()
    view.frame.size = view.fittedSize(maxWidth: 320)
    view.layoutSubtreeIfNeeded()
    #expect(cells[0].height(for: cells[0].frame.width) > cells[0].intrinsicContentSize.height)
    for cell in cells.dropFirst() {
        #expect(cell.frame.minY == cells[0].frame.minY)
        #expect(cell.height(for: cell.frame.width) == cell.intrinsicContentSize.height)
    }
}

@MainActor @Test func candidateSelectionUsesReadableDefaultsWithoutOverridingSavedColors() {
    for dark in [true, false] {
        var style = CandidateStyle()
        for fill in [NSColor.white, .black] {
            style.setColor(fill, for: .selection, dark: dark)
            let black = KeyboardContrast.useBlack(on: fill.cgColor)
            for ink in [CandidateStyle.Ink.selectedText, .selectedNumber] {
                #expect(style.color(ink, dark: dark) == (black ? NSColor.black : NSColor.white))
            }
        }
        style.setColor(NSColor(srgbRed: 1, green: 0, blue: 0, alpha: 1), for: .selectedNumber, dark: dark)
        let restored = CandidateStyle.load(style.encoded)
        #expect(restored.color(.selectedNumber, dark: dark).greenComponent == 0)
        #expect(restored.color(.selectedText, dark: dark) == NSColor.white)
    }
}

@MainActor @Test func firstRowFollowsTheViewportThroughInterruptedExpansionAndCollapse() throws {
    let view = CandidateView(preview: true)
    let words = ["多少啊", "打算", "大事", "大师", "大赛", "大叔", "大树", "打扫", "到达"]
    func display(expanded: Bool) -> [CandidateButton] {
        view.configure(style: CandidateStyle(), expanded: expanded, canExpand: true, tab: .frequency,
                       preedit: "", page: 0, last: false, conversion: false)
        let buttons = words.enumerated().map { view.addWord(Candidate(index: $0.offset, text: $0.element)) }
        view.finishUpdates()
        return buttons
    }
    let buttons = display(expanded: false)
    let compact = view.contentSize
    view.frame.size = compact
    view.layoutSubtreeIfNeeded()
    let starts = buttons.prefix(6).map(\.frame)
    let grid = display(expanded: true)
    let size = view.fittedSize(maxWidth: compact.width, matching: compact.width)
    #expect(view.compactHeight == compact.height)
    view.frame.size = size
    view.layoutSubtreeIfNeeded()
    let targets = grid.prefix(6).map(\.frame)
    #expect(starts != targets)
    view.revealSize = size
    for progress: CGFloat in [0, 0.2, 0.8, 0.5, 0.1, 0.5, 1, 0.8, 0] {
        view.frame.size.height = compact.height + (size.height - compact.height) * progress
        view.layoutSubtreeIfNeeded()
        for i in 0..<6 {
            let left = starts[i].minX + (targets[i].minX - starts[i].minX) * progress
            let right = starts[i].maxX + (targets[i].maxX - starts[i].maxX) * progress
            #expect(abs(grid[i].frame.minX - left) < 0.01)
            #expect(abs(grid[i].frame.maxX - right) < 0.01)
        }
        #expect(view.shortcut(1)?.text == words[0])
    }
    view.revealSize = nil
    view.frame.size = size
    view.layoutSubtreeIfNeeded()
    #expect(grid.prefix(6).map(\.frame) == targets)
    #expect(CandidateTransition.remainingDuration(0.2, from: 75, to: 100, fullDistance: 100) == 0.1)
    #expect(CandidateTransition.remainingDuration(0.2, from: 100, to: 0, fullDistance: 100) == 0.2)
}

@Test func wrappedRowMotionUsesDisplayPixelsAndStaysOnTheCorrectSideOfText() {
    for above in [false, true] {
        let caret = CGRect(x: -300, y: 600, width: 0, height: 20)
        let from = CGRect(x: -450, y: above ? 624 : 567, width: 398, height: 29)
        let to = CGRect(x: -450, y: above ? 624 : 513, width: 398, height: 83)
        let resize = CandidateTransition(from: from, to: to, caret: caret, begin: 0, duration: 1, scale: 2)
        var heights = Set<CGFloat>()
        for tick in 0...120 {
            let frame = resize.frame(at: Double(tick) / 120)
            #expect(above ? frame.minY == 624 : frame.maxY == 596)
            #expect(frame.width == 398 && frame.minX == -450)
            #expect((frame.height * 2).rounded() == frame.height * 2)
            heights.insert(frame.height)
        }
        #expect(heights.count > 55)
    }
}

@MainActor @Test func previewKeepsTheHighlightedCandidateWithoutReusingItsPosition() {
    let view = CandidateView(preview: true)
    let words = [Candidate(index: 3, text: "今天"), Candidate(index: 1, text: "明天")]
    for reversed in [false, true] {
        var style = CandidateStyle()
        style[.wordSize] = reversed ? 24 : 16
        view.configure(style: style, expanded: reversed, canExpand: true, tab: .frequency,
                       preedit: "", page: 0, last: true, conversion: false)
        let buttons = (reversed ? Array(words.reversed()) : words).map { view.addWord($0) }
        view.finishUpdates()
        view.highlight(words[1])
        #expect(buttons.filter(\.current).map(\.word) == [words[1]])
        view.highlight(Candidate(index: 1, text: "其他"))
        #expect(buttons.first?.current == true)
    }
}

@MainActor @Test func expandedNavigationUsesVisibleTabsAndSkipsHeadingRows() throws {
    let view = CandidateView(preview: true)
    var style = CandidateStyle()
    style[.columns] = 3
    var selected: CandidateTab?
    view.changeTab = { selected = $0 }
    func populate(expanded: Bool, tab: CandidateTab) -> [CandidateButton] {
        view.configure(style: style, expanded: expanded, canExpand: true, tab: tab,
                       preedit: "", page: 0, last: false, conversion: false)
        var cells = [CandidateButton]()
        for i in 0..<8 {
            if i == 4 { view.addHeading("分组") }
            cells.append(view.addWord(Candidate(index: i, text: "词" + String(i))))
        }
        view.finishUpdates()
        view.frame.size = view.contentSize
        view.layoutSubtreeIfNeeded()
        return cells
    }
    let cells = populate(expanded: true, tab: .frequency)
    #expect(view.adjacentRow(to: cells[0], backward: true) == nil)
    #expect(view.adjacentRow(to: cells[2], backward: false) === cells[3])
    #expect(view.adjacentRow(to: cells[3], backward: false) === cells[4])
    #expect(view.adjacentRow(to: cells[6], backward: true) === cells[3])
    #expect(view.adjacentRow(to: cells[7], backward: false) == nil)
    #expect(view.cycleTab(backward: true) && selected == .components)
    _ = populate(expanded: true, tab: .components)
    #expect(view.cycleTab(backward: false) && selected == .frequency)
    _ = populate(expanded: false, tab: .frequency)
    #expect(!view.cycleTab(backward: false))
    style.showFilters = false
    _ = populate(expanded: true, tab: .frequency)
    #expect(!view.cycleTab(backward: true))
}

@MainActor @Test func systemFilterBarStaysPutAndReadingsKeepTheOriginalCandidate() throws {
    let view = CandidateView(preview: true)
    var style = CandidateStyle()
    style[.columns] = 9
    let words = ["骉", "驫", "明"].enumerated().map { Candidate(index: -100 - $0.offset, text: $0.element) }
    var initial: CGRect?
    for (index, tab) in CandidateTab.allCases.enumerated() {
        view.configure(style: style, expanded: true, canExpand: true, tab: tab, preedit: "",
                       page: 0, last: true, conversion: false)
        if tab == .radical || tab == .strokes { view.addHeading(tab == .radical ? "马" : "9") }
        let buttons = words.map { view.addWord($0) }
        view.finishUpdates()
        view.frame.size = view.fittedSize(maxWidth: 420, matching: 420)
        view.layoutSubtreeIfNeeded()
        #expect(view.frame.height == 183)
        let bar = try #require(view.subviews.flatMap(\.subviews).compactMap { $0 as? CandidateFilterBar }.first)
        #expect(bar.role == .valueSelection && bar.selectedSegment == index)
        if let initial { #expect(bar.frame == initial) } else { initial = bar.frame }
        if tab == .components {
            #expect(buttons[0].frame.minY == buttons[1].frame.minY)
            #expect(buttons[2].frame.minY > buttons[0].frame.minY)
            #expect(buttons[0].toolTip?.contains("biāo") == true)
        }
        #expect(view.shortcut(1) == words[0])
    }
}

@Test func macRadicalIndexOrdersGroupsWithoutReorderingTheirWords() throws {
    let root = (0..<4).reduce(URL(fileURLWithPath: #filePath)) { value, _ in value.deletingLastPathComponent() }
    let data = try Data(contentsOf: root.appending(path: "Android/app/src/main/res/raw/cjk_meta.bin"))
    let index = try #require(HanIndex(data))
    let words = ["河", "何", "候", "一", "三", "海", "水", "𠀀"].enumerated()
        .map { Candidate(index: $0.offset, text: $0.element) }
    let groups = CandidateFilter.radical.groups(words, index: index)
    #expect(groups.first?.heading == "一")
    #expect(groups.last?.heading == "?")
    #expect(groups.first { $0.heading == "氵" }?.words.map(\.index) == [0, 5])
    #expect(groups.first { $0.heading == "亻" }?.words.map(\.index) == [1, 2])
}

@MainActor @Test func filteredPagesKeepShortcutsAndCreateForgetMenusOnlyOnDemand() throws {
    let view = CandidateView(preview: true)
    let words = (0..<512).map { Candidate(index: 900 - $0, text: String($0)) }
    let groups = [CandidateGroup(heading: "一", words: Array(words.prefix(18))),
                  CandidateGroup(heading: "水", words: Array(words.dropFirst(18)))]
    var first: CandidateButton?
    let click = try #require(NSEvent.mouseEvent(with: .rightMouseDown, location: .zero, modifierFlags: [],
        timestamp: 0, windowNumber: 0, context: nil, eventNumber: 0, clickCount: 1, pressure: 1))
    for limit in [18, 64, 128, 512] {
        view.configure(style: CandidateStyle(), expanded: true, canExpand: true, tab: .radical,
                       preedit: "", page: 0, last: false, conversion: false)
        let buttons = view.addGroups(groups, numbered: true, limit: limit)
        view.finishUpdates()
        #expect(buttons.map(\.word) == Array(words.prefix(limit)))
        #expect(view.shortcut(0) == words[9])
        if let first { #expect(first === buttons[0]) } else { first = buttons[0] }
        let last = try #require(buttons.last)
        last.target = view
        #expect(last.menu(for: click) == nil)
        last.forgetAction = #selector(NSResponder.cancelOperation(_:))
        #expect(last.menu == nil)
        let menu = try #require(last.menu(for: click))
        #expect(menu.items.first?.representedObject as? Candidate == words[limit - 1])
        #expect(last.menu == nil)
    }
}
