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
