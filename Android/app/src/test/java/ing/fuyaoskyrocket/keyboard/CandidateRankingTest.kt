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

    @Test fun singleCharacterPromotionNeedsStrongContextAndAbsoluteConfidence() {
        val words = arrayOf(CandidateWord("", "明", ""), CandidateWord("", "命", ""))
        fun choose(context: String, score: Float) = rankCandidates(words, context, mapOf("明" to -8f, "命" to score),
            mapOf("明" to 20000, "命" to 10000), emptyList(), emptyList(), true) { 0.0 }
        assertEquals(1, choose("中国革", -1f)?.items?.first()?.engineIndex)
        assertNull(choose("革", -1f))
        assertNull(choose("中国革", -7f))
    }

    @Test fun exactLongerPathsNeedALargeLeadAndCannotOverridePreferenceOrCustomKeys() {
        val words = arrayOf(CandidateWord("", "按机关", ""))
        fun choose(allow: Boolean = true, preferred: Boolean = false) = rankCandidates(
            words, "由公", mapOf("按机关" to -6f, "安机关" to -1f), emptyMap(),
            listOf("安机关"), emptyList(), allow
        ) { if (preferred && it == "按机关") 1.0 else 0.0 }
        assertEquals("安机关", choose()?.words?.first()?.text)
        assertEquals("按机关", choose(allow = false)?.words?.first()?.text)
        assertEquals("按机关", choose(preferred = true)?.words?.first()?.text)
    }

    @Test fun comparesCompleteTwoCharacterPathsAgainstFuzzyAndPrefixMatches() {
        val first = CandidateWord("1", "查看", "")
        val second = CandidateWord("2", "价", "")
        val path = "价格"
        fun choose(words: Array<CandidateWord>, context: String, allow: Boolean = true) = rankCandidates(
            words, context, mapOf("查看" to -5.0f, "价" to -6.0f, path to -2.2f), mapOf(path to 50000),
            listOf(path), emptyList(), allow
        ) { 0.0 }
        val menu = checkNotNull(choose(arrayOf(first, second), "实际"))
        assertEquals(path, menu.words.first().text)
        assertNull(menu.engineIndex(0))
        assertEquals(0, menu.engineIndex(1))
        assertEquals(1, menu.engineIndex(2))
        assertEquals("查看", choose(arrayOf(first, second), "")?.words?.first()?.text)
        assertEquals("查看", choose(arrayOf(first, second), "实际", false)?.words?.first()?.text)
        assertEquals("查看", choose(arrayOf(first.copy(comment = "拆字"), second), "实际")?.words?.first()?.text)
        assertEquals(path, choose(arrayOf(second), "实际")?.words?.first()?.text)
    }

    @Test fun personalPreferenceCanBreakATieButCannotDisturbProtectedSlots() {
        val words = arrayOf(CandidateWord("", "协议", ""), CandidateWord("", "写意", ""))
        val history = PersonalScores(Preferences())
        val id = learningId("写意")
        val now = System.currentTimeMillis()
        repeat(30) { i ->
            history.add(Receipt(Stamp(i + 1L, "a".repeat(32)), now, id,
                rival = learningId("协议"), position = 2, code = learningId("xieyi")))
        }
        fun rank(allow: Boolean) = rankCandidates(words, "", mapOf("写意" to -5f, "协议" to -4f),
            mapOf("协议" to 6000, "写意" to 5000), emptyList(), emptyList(), allow) {
            history.bonus(learningId(it), "", 0, null) + history.code(learningId(it), learningId("xieyi"))
        }
        assertEquals("写意", rank(true)?.words?.first()?.text)
        assertNull(rank(false))
    }

    @Test fun promotionRequiresRecentPersonalEvidenceAndAnUnprotectedSlot() {
        val known = Recall("九点",true,4,12345)
        assertTrue(known.established(12346))
        assertFalse(known.copy(count=3).established(12346))
        assertFalse(known.established(12345+91L*86400000))
        fun rank(allowed: Boolean) = requireNotNull(rankCandidates(arrayOf(base[0]),"",
            mapOf("酒店" to -4f,"九点" to -3f),emptyMap(),listOf("九点"),emptyList(),allowed,
            personalPaths=setOf("九点"),established=setOf("九点")) { if (it=="九点") 2.0 else 0.0 })
        assertEquals("九点",rank(true).words.first().text)
        assertTrue(rank(true).canConfirmFirst)
        assertEquals("酒店",rank(false).words.first().text)
        assertTrue(rank(false).items[1].requiresTap)
    }
}
