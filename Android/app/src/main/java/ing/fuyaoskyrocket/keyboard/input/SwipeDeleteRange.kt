// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

import android.view.inputmethod.InputConnection
import java.text.BreakIterator
import java.util.Locale

/** One bounded window around the original caret. Never re-segment as the selection moves. */
internal class SwipeDeleteRange private constructor(
    private val anchor: Int,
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
        val snapshot = connection.readWindow(caret - (anchor - start)) ?: return false
        return matches(snapshot.text.toString(), snapshot.selectionStart, snapshot.selectionEnd, snapshot.offset, start)
    }

    companion object {
        private const val BEFORE = 256
        private const val AFTER = 16

        private fun InputConnection.readWindow(before: Int) = try {
            getSurroundingText(before, AFTER, 0)
        } catch (_: RuntimeException) {
            null // An editor may reject surrounding-text queries or disconnect during a swipe.
        }

        fun read(connection: InputConnection, anchor: Int, byWord: Boolean): SwipeDeleteRange? {
            val snapshot = connection.readWindow(BEFORE) ?: return null
            if (snapshot.selectionStart != snapshot.selectionEnd || snapshot.text.length > BEFORE + AFTER) return null
            return capture(snapshot.text.toString(), snapshot.selectionStart, snapshot.offset, anchor, byWord)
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
