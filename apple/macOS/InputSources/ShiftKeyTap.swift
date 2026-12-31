// SPDX-License-Identifier: LGPL-2.1-or-later
import AppKit
import Carbon

/// Per IMK client. Use the aggregate flag to wait for both Shift keys to
/// come up, but match the physical key that started a single tap.
struct ShiftKeyTap {
    static let preference = "shiftSwitchesLanguage"
    private var held = false
    private var pending: (code: UInt16, time: TimeInterval)?

    mutating func cancel() { pending = nil }

    mutating func flagsChanged(keyCode: UInt16, flags: NSEvent.ModifierFlags,
                               timestamp: TimeInterval, enabled: Bool) -> Bool {
        let wasHeld = held
        held = flags.contains(.shift)
        guard enabled, keyCode == kVK_Shift || keyCode == kVK_RightShift,
              flags.isDisjoint(with: [.command, .control, .option, .function]) else {
            cancel()
            return false
        }
        if held {
            pending = wasHeld ? nil : (keyCode, timestamp)
            return false
        }
        defer { cancel() }
        guard wasHeld, let pending, keyCode == pending.code else { return false }
        return (0...0.5).contains(timestamp - pending.time)
    }
}
