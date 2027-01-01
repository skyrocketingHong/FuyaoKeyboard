// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

/** Main-thread state only. Never retain editor text or a key view between events. */
internal class PredictionBackspace {
    private var claimed: Long? = null
    private var held: Long? = null
    var deletionPending = false

    // A rapid second tap may arrive before the engine's empty-candidate event.
    fun claim(id: Long, busy: Boolean): Boolean {
        if (busy || id == claimed) return false
        claimed = id
        return true
    }

    fun hardwareDown(downTime: Long, repeats: Int, plain: Boolean, dismiss: () -> Boolean): Boolean {
        if (repeats == 0) held = downTime.takeIf { plain && dismiss() }
        return held == downTime
    }

    fun hardwareUp(downTime: Long): Boolean {
        if (held != downTime) return false
        held = null
        return true
    }

    // Deleting an emoji or a selection can move more than one UTF-16 unit and
    // trigger an editor rebind even though the user did not move the cursor.
    fun cursorUpdate(oldStart: Int, oldEnd: Int, start: Int, end: Int): Boolean {
        if (!deletionPending || oldStart == start && oldEnd == end) return false
        deletionPending = false
        return start == end && start >= 0 && start < maxOf(oldStart, oldEnd)
    }
}
