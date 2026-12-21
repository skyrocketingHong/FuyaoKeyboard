// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.lm.*
import org.junit.Assert.*
import org.junit.Test

class CandidateRankingTest {
    private val base = arrayOf("酒店", "九点", "久店", "酒").mapIndexed { i, text ->
        CandidateWord((i + 1).toString(), text, "")
    }.toTypedArray()

    private fun ranked(context: String, rival: Float, bonus: Double = 0.0, canPromote: Boolean = true) =
        rankCandidates(base, context, mapOf("酒店" to -5f, "九点" to rival, "久店" to -1f),
            mapOf("酒店" to 80000, "九点" to 70000, "久店" to 1), emptyList(), emptyList(), canPromote) {
            if (it == "九点") bonus else 0.0
        }?.items?.map { it.engineIndex } ?: base.indices.toList()

    @Test fun keepsRareWordsWeakMarginsAndOutOfVocabularyWordsInCheck() {
        assertEquals(0, ranked("", -0.1f).first())
        assertEquals(0, ranked("订个", -4.92f).first())
        assertEquals(0, ranked("早上", -1f, canPromote = false).first())
        assertEquals(listOf(1, 0, 2, 3), ranked("早上", -1f))
        assertEquals(1, ranked("", -5f, bonus = 1.5).first())
    }

    @Test fun duplicatesAndAnnotationsKeepTheirOriginalIdentity() {
        val words = arrayOf(base[0], base[1], base[1].copy(comment = "A"), base[3])
        assertNull(rankCandidates(words, "早上", mapOf("酒店" to -10f, "九点" to -1f),
            mapOf("九点" to 2000), emptyList(), emptyList(), true) { 0.0 })
    }

    @Test fun generatedItemsKeepNativeIndicesAndNeverDuplicateFuzzyMatches() {
        val edit = LocalWord(CandidateWord("", "酒店", "↺"), null, true)
        val order = checkNotNull(rankCandidates(base, "", mapOf("九典" to -4f), emptyMap(),
            listOf("九典"), listOf(edit, edit.copy(word = edit.word.copy(text = "九典"))), true) { 0.0 })
        assertEquals(listOf("酒店", "九点", "久店", "九典", "酒"), order.words.map { it.text })
        assertEquals(listOf(0, 1, 2, null, 3, 4), (0..5).map(order::engineIndex))
    }
}
