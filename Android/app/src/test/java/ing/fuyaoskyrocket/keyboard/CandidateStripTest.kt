// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.CandidateStrip
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.expandedOffset
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.nextCandidatePage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CandidateStripTest {
    private fun page(start: Int, count: Int) = Array(count) { CandidateWord("", (start + it).toString(), "") }

    @Test fun prefetchAppendsWithoutTruncatingOrChangingAbsoluteIndices() {
        val strip = CandidateStrip(page(0, 16), -1)
        assertEquals(16, strip.words.size)
        assertNull(strip.requestOffset(5))
        assertEquals(16, strip.requestOffset(11))
        strip.append(16, page(16, 32), 32)
        assertNull(strip.requestOffset(15))
        assertEquals(48, strip.requestOffset(47))
        strip.append(48, page(48, 1), 32)
        assertEquals(49, strip.total)
        assertEquals((0..48).map(Int::toString), strip.words.map { it.text })
        assertNull(strip.requestOffset(48))
    }

    @Test fun emptyAndKnownEndsStopAndNewCompositionOwnsItsOwnPages() {
        val old = CandidateStrip(page(0, 16), -1)
        val replacement = CandidateStrip(page(0, 2), 2)
        old.append(16, emptyArray(), 32)
        assertEquals(16, old.total)
        assertNull(old.requestOffset(15))
        assertNull(replacement.requestOffset(1))
        assertEquals(2, replacement.words.size)
        assertNull(CandidateStrip(emptyArray(), -1).requestOffset(-1))
    }

    @Test fun expansionUsesCompleteAbsolutePositionsAndKeepsClippedWords() {
        assertEquals(-1, expandedOffset(-1, -1, 0))
        assertEquals(-1, expandedOffset(0, 3, 4))
        assertEquals(0, expandedOffset(-1, -1, 1))
        assertEquals(5, expandedOffset(0, 4, -1))
        assertEquals(25, expandedOffset(19, 24, 26))
        assertEquals(0, expandedOffset(20, 25, 26))
    }

    @Test fun expandedPageKeepsSingleTailAndStopsAfterShortRead() {
        assertEquals(150, nextCandidatePage(6, 144, 144, 151))
        assertNull(nextCandidatePage(6, 144, 144, 150))
        assertNull(nextCandidatePage(150, 1, 48, 151))
        assertEquals(198, nextCandidatePage(150, 48, 48, -1))
        assertNull(nextCandidatePage(198, 0, 48, -1))
    }
}
