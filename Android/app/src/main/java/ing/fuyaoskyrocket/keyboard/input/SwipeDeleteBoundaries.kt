// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

import java.text.BreakIterator
import java.util.Locale

/** UTF-16 offsets in the captured prefix, from the original caret to the leftmost safe stop. */
internal fun swipeDeleteBoundaries(before: String, byWord: Boolean, truncated: Boolean): IntArray {
    if (before.isEmpty() || before.last().isHighSurrogate()) return intArrayOf(before.length)
    val characters = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(before) }
    val units = if (byWord) {
        BreakIterator.getWordInstance(Locale.CHINESE).apply { setText(before) }
    } else characters
    val minimum = if (truncated) firstCompleteOffset(before) else 0
    val stops = IntArray(before.length + 1)
    var count = 0
    stops[count++] = units.last()
    while (true) {
        val start = units.previous()
        if (start < minimum) break
        if (truncated && start > 0 && before[start - 1] == '\u200D') continue
        if (byWord) {
            // Word iterators may split emoji even where the character iterator does not.
            if (!characters.isBoundary(start)) continue
            // Take the space before a word with it, without crossing a paragraph boundary.
            if (start > 0 && before[start - 1].horizontalSpace() && before[start] !in "\r\n\u2028\u2029") continue
        }
        stops[count++] = start
    }
    return stops.copyOf(count)
}

private fun Char.horizontalSpace() = this == '\t' || category == CharCategory.SPACE_SEPARATOR

private fun firstCompleteOffset(text: String): Int {
    if (text.first().horizontalSpace()) return 0
    // Skip any orphan surrogate and the first possibly partial unit that follows it.
    // A cut through regional indicators changes the pairing of the entire flag run.
    val first = if (text.first().isLowSurrogate()) 1 else 0
    var offset = first
    while (offset < text.length && text.codePointAt(offset) in 0x1F1E6..0x1F1FF) offset += 2
    return maxOf(first + 1, offset)
}
