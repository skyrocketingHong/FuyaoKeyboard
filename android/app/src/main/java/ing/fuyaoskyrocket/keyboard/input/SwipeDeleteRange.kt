// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

import android.text.InputType
import android.view.inputmethod.InputConnection
import ing.fuyaoskyrocket.keyboard.lm.ModelAccess
import java.text.BreakIterator
import java.util.Locale

// Disabling spelling or completion limits model readback, not a user-initiated local edit.
// Respect the strictest session policy for confidential, unknown, address and remote fields.
internal fun canSwipeDelete(inputType: Int, access: ModelAccess, remote: Boolean) =
    !remote && inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
        (access == ModelAccess.Context || access == ModelAccess.CommitOnly)

/** One bounded window around the original caret. Never re-segment as the selection moves. */
internal class SwipeDeleteRange private constructor(
    val anchor: Int,
    private val text: String,
    private val caret: Int,
    private val stops: IntArray
) {
    val limit get() = stops.lastIndex

    fun start(step: Int) = anchor - caret + stops[step.coerceIn(0, limit)]

    fun matches(current: String, from: Int, to: Int, offset: Int, start: Int): Boolean =
        from == caret - (anchor - start) && to == caret && current == text &&
            (offset == -1 || offset == anchor - caret)

    fun confirmed(connection: InputConnection, start: Int): Boolean {
        val selected = anchor - start
        if (selected !in 1..caret) return false
        val snapshot = connection.readWindow(caret - selected, selected) ?: return false
        return matches(snapshot.text, snapshot.from, snapshot.to, snapshot.offset, start)
    }

    companion object {
        private const val BEFORE = 256
        private const val AFTER = 16

        private class Window(val text: String, val from: Int, val to: Int, val offset: Int)

        // The service applies one timeout to the whole read, including any legacy calls.
        private fun InputConnection.readWindow(before: Int, selected: Int): Window? {
            try {
                val snapshot = try {
                    getSurroundingText(before, AFTER, 0)
                } catch (_: UnsupportedOperationException) {
                    null
                }
                if (snapshot != null) {
                    // Never retry a conflicting snapshot using a different API.
                    val from = snapshot.selectionStart
                    val to = snapshot.selectionEnd
                    if (from !in 0..before || to != from + selected || snapshot.text.length - to !in 0..AFTER)
                        return null
                    return Window(snapshot.text.toString(), from, to, snapshot.offset)
                }

                // These calls have no absolute offset. Read up to the original window's
                // left edge so an unexpected prefix cannot look like a matching suffix.
                val left = getTextBeforeCursor(BEFORE - selected, 0) ?: return null
                val middle = getSelectedText(0) ?: ""
                if (left.length > before || middle.length != selected) return null
                val right = getTextAfterCursor(AFTER, 0) ?: return null
                if (right.length > AFTER) return null
                return Window(left.toString() + middle + right, left.length, left.length + selected, -1)
            } catch (_: RuntimeException) {
                return null // The editor may have disconnected mid-read.
            }
        }

        fun read(connection: InputConnection, anchor: Int, byWord: Boolean): SwipeDeleteRange? {
            val snapshot = connection.readWindow(BEFORE, 0) ?: return null
            return capture(snapshot.text, snapshot.from, snapshot.offset, anchor, byWord)
        }

        internal fun capture(text: String, caret: Int, offset: Int, anchor: Int, byWord: Boolean): SwipeDeleteRange? {
            if (caret !in 1..minOf(text.length, BEFORE, anchor) || text.length - caret > AFTER ||
                offset != -1 && offset != anchor - caret) return null
            val characters = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) }
            if (!characters.isBoundary(caret)) return null
            val stops = swipeDeleteBoundaries(text.substring(0, caret), byWord, anchor > caret)
            if (stops.size < 2) return null
            return SwipeDeleteRange(anchor, text, caret, stops)
        }
    }
}
