// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.*
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class CandidateFilterTest {
    private val samples = listOf("后面", "侯", "候", "厚", "吼", "喉", "后", "🐒", "𠀀", "A", "侯")
        .mapIndexed { i, text -> IndexedValue(300 + i, CandidateWord("", text, "")) }
    private val han by lazy { HanIndex(File("src/main/res/raw/cjk_meta.bin").inputStream()) }

    @Test fun basicBlockHasOneCompleteOrderPerScalar() {
        for (cp in 0x4e00..0x9fff) {
            val info = checkNotNull(han[cp])
            assertTrue(info.count in 1..64 && info.order.all { it in STROKES })
        }
        assertNull(han[0x20000])
        assertEquals(listOf(6, 9, 10, 9, 7, 12), "后侯候厚吼喉".map { han[it.code]!!.count })
        assertEquals("口亻亻厂口口", "后侯候厚吼喉".map { han[it.code]!!.component }.joinToString(""))
        assertEquals("讠", han['话'.code]!!.component.toString())
    }

    @Test fun groupOrderIsNumericAndStableWithinEachGroup() {
        val rows = filterCandidates(samples, CandidateFilter.Strokes, "", han)
        assertEquals(listOf("6", "7", "9", "10", "12", "?"), rows.map { it.heading })
        assertEquals(listOf(301, 303, 310), rows[2].words.map { it.index })
        val people = filterCandidates(samples, CandidateFilter.Radical, "", han).first { it.heading == "亻" }
        assertEquals(listOf(301, 302, 310), people.words.map { it.index })
    }

    @Test fun unknownRadicalStaysLastEvenWhenItHasTheMostMatches() {
        val words = listOf("𠀀", "厚", "𠀁", "侯", "𠀂", "候").mapIndexed { i, text ->
            IndexedValue(i, CandidateWord("", text, ""))
        }
        val groups = filterCandidates(words, CandidateFilter.Radical, "", han)
        assertEquals(listOf("亻", "厂", "?"), groups.map { it.heading })
        assertEquals(listOf(0, 2, 4), groups.last().words.map { it.index })
    }

    @Test fun narrowingPrefixNeverChangesOriginalIndices() {
        fun indices(mode: CandidateFilter, prefix: String) =
            filterCandidates(samples, mode, prefix, han).flatMap { it.words }.map { it.index }
        assertEquals(listOf(300, 306), indices(CandidateFilter.All, "丿丿"))
        assertEquals(listOf(306), indices(CandidateFilter.Han, "丿丿"))
        assertEquals(listOf(302), indices(CandidateFilter.Radical, "丿丨丨"))
        assertEquals(listOf(304, 305), indices(CandidateFilter.Han, "丨┐一"))
        assertEquals(listOf(301, 302, 303, 304, 305, 306, 308, 310), indices(CandidateFilter.Han, ""))
    }

    @Test fun emojiSearchHandlesFlagsJoinersAndActualKeycaps() {
        assertTrue(containsEmoji("笑😄"))
        assertTrue(containsEmoji("🇨🇳"))
        assertTrue(containsEmoji("1️⃣"))
        assertTrue(containsEmoji("👨‍👩‍👧"))
        assertFalse(containsEmoji("123 #*"))
        assertEquals(307, filterCandidates(samples, CandidateFilter.Emoji, "一", null).single().words.single().index)
    }
}
