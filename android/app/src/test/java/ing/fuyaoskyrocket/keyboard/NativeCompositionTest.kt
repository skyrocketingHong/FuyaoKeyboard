// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.core.NativeComposition
import ing.fuyaoskyrocket.keyboard.core.NativeCandidates
import ing.fuyaoskyrocket.keyboard.lm.LocalOrder
import ing.fuyaoskyrocket.keyboard.lm.LocalWord
import ing.fuyaoskyrocket.keyboard.lm.preservesMenu
import ing.fuyaoskyrocket.keyboard.nativeime.NativeWord
import org.junit.Assert.*
import org.junit.Test

class NativeCompositionTest {
    @Test fun prefixSelectionRetainsUndeliveredTailAndCanBeUndone() {
        val session = NativeComposition()
        "ni'hao".forEach { assertTrue(session.insert(it)) }
        assertNull(session.choose(NativeWord("你", 2)))
        assertEquals("你hao", session.preedit)
        assertEquals("ni'hao", session.code)
        assertTrue(session.backspace())
        assertEquals("ni'hao", session.preedit)
        assertNull(session.choose(NativeWord("你", 2)))
        assertEquals("你好", session.choose(NativeWord("好", 3)))
        session.clear()
        assertTrue(session.empty)
        assertFalse(session.backspace())
    }

    @Test fun segmentedChoicesKeepOnlyConfirmedDictionaryReadings() {
        val session = NativeComposition()
        "nihao".forEach { session.insert(it) }
        assertNull(session.choose(NativeWord("你", 2, reading="ni")))
        assertFalse(session.whole)
        val last = NativeWord("好",3,reading="hao")
        assertEquals("你好",session.choose(last))
        assertEquals("ni hao",session.reading(last))
        assertNull(session.reading(last.copy(reading="")))
    }

    @Test fun editingAndPageChangesInvalidateStaleResults() {
        val session = NativeComposition()
        "niho".forEach { session.insert(it) }
        session.replace((1..20).map { NativeWord("词$it", 4) })
        session.turn(1)
        assertEquals(1, session.page)
        session.move(3)
        session.insert('a')
        assertEquals("nihao", session.code)
        assertTrue(session.words.isEmpty())
        assertEquals(0, session.page)
        session.delete()
        assertEquals("niha", session.code)
        assertTrue(NativeComposition.accepts("jyutping", '6', true))
        assertTrue(NativeComposition.accepts("t9", '6', false))
        assertFalse(NativeComposition.accepts("pinyin", '6', true))
    }

    @Test fun fuzzyPolicyCannotPromoteCorrectionsOrPrefixes() {
        val alias = NativeWord("世纪", 4, fuzzy = true)
        val exact = NativeWord("四季", 4)
        val prefix = NativeWord("是", 2, fuzzy = true)
        val other = NativeWord("修正", 4, correction = true)
        val words = listOf(exact, prefix, other, alias)
        assertEquals(alias, NativeCandidates.prioritize(words, "fuzzy", 4).first())
        assertEquals(exact, NativeCandidates.prioritize(words.reversed(), "exact", 4).first())
        assertEquals(words, NativeCandidates.prioritize(words, "smart", 4))
        assertNull(NativeCandidates.correctionEdit("siji", alias))
    }

    @Test fun rimeCanOnlyPermuteOriginalIdsAndText() {
        val a = CandidateWord("", "字", "A")
        val b = a.copy(comment = "B")
        val base = arrayOf(a, b)
        val items = listOf(LocalWord(b, 1), LocalWord(a, 0))
        assertTrue(LocalOrder(items, 2).preservesMenu(base))
        assertFalse(LocalOrder(items + LocalWord(a, null), 2).preservesMenu(base))
        assertFalse(LocalOrder(listOf(items.first(), items.first()), 2).preservesMenu(base))
        assertFalse(LocalOrder(listOf(LocalWord(a, 1), LocalWord(b, 0)), 2).preservesMenu(base))
    }
}
