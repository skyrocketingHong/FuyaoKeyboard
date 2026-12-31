// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import Carbon
import Testing
@testable import MacCandidateUI

@Test func tappingEitherShiftKeySwitchesOnlyOnceOnRelease() {
    var tap = ShiftKeyTap()
    for code in [kVK_Shift, kVK_RightShift].map(UInt16.init) {
        let down = tap.flagsChanged(keyCode: code, flags: [.shift], timestamp: 1, enabled: true)
        let up = tap.flagsChanged(keyCode: code, flags: [], timestamp: 1.1, enabled: true)
        let duplicate = tap.flagsChanged(keyCode: code, flags: [], timestamp: 1.2, enabled: true)
        #expect(!down && up && !duplicate)
    }
}

@Test func shiftChordsHoldsDisabledTapsAndOverlappingKeysDoNotToggle() {
    let left = UInt16(kVK_Shift), right = UInt16(kVK_RightShift)
    var tap = ShiftKeyTap()
    func event(_ flags: NSEvent.ModifierFlags, code: UInt16 = UInt16(kVK_Shift),
               time: TimeInterval = 1, enabled: Bool = true) -> Bool {
        tap.flagsChanged(keyCode: code, flags: flags, timestamp: time, enabled: enabled)
    }
    for modifier in [NSEvent.ModifierFlags.command, .option, .control, .function] {
        #expect(!event([.shift, modifier]))
        #expect(!event([]))
        #expect(!event(.shift))
        #expect(!event([.shift, modifier], code: UInt16(kVK_Command)))
        #expect(!event(.shift, code: UInt16(kVK_Command)))
        #expect(!event([]))
    }
    #expect(!event(.shift))
    tap.cancel()
    #expect(!event([]))
    #expect(!event(.shift))
    #expect(!event([], time: 1.6))
    #expect(!event(.shift, enabled: false))
    #expect(!event([]))
    #expect(!event(.shift))
    #expect(!event([], enabled: false))
    #expect(!event(.shift, code: left))
    #expect(!event(.shift, code: right))
    #expect(!event(.shift, code: left))
    #expect(!event([], code: right))
    #expect(!event(.shift))
    #expect(!event([], code: right))
    #expect(!event(.shift))
    tap = ShiftKeyTap()
    #expect(!event([]))
}
