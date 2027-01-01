// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.candidates.horizontal

import ing.fuyaoskyrocket.keyboard.core.CandidateWord

/** Each engine update owns a fresh strip, even when its first page looks identical. */
internal class CandidateStrip(first: Array<CandidateWord>, total: Int) {
    val words = first.toMutableList()
    var total = if (first.isEmpty()) 0 else total
        private set

    fun requestOffset(lastVisible: Int): Int? {
        if (lastVisible < 0 || lastVisible < words.size - 5) return null
        return words.size.takeIf { total < 0 || it < total }
    }

    fun append(offset: Int, page: Array<CandidateWord>, limit: Int) {
        require(offset == words.size)
        words.addAll(page)
        if (page.size < limit) total = words.size
    }
}

internal fun nextCandidatePage(offset: Int, received: Int, limit: Int, total: Int): Int? {
    val next = offset + received
    return next.takeIf { received == limit && (total < 0 || next < total) }
}

/** Negative means all words fit. A clipped trailing word belongs in the expanded list.
 * At the far end, keep expansion available to return to the beginning. */
internal fun expandedOffset(firstComplete: Int, lastComplete: Int, total: Int): Int {
    if (total == 0) return -1
    val next = lastComplete + 1
    if (total < 0 || next < total) return next
    return if (firstComplete == 0) -1 else 0
}
