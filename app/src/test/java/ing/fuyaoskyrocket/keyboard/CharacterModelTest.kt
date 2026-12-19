// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.lm.*
import org.junit.Assert.*
import org.junit.Test

class CharacterModelTest {
    private val tokens = listOf("<pad>", "<unk>", "<bos>", "<eos>", "九", "点", "酒", "店", "𠮷")

    @Test fun usesSharedContextCausalShiftAndActiveVocabulary() {
        val model = CharacterModel(tokens, 4) { ids, rows, labels ->
            assertEquals(2, rows)
            assertArrayEquals(longArrayOf(1, 8, 5, 4, 1, 8, 5, 0), ids)
            assertArrayEquals(intArrayOf(0, 0, 4, 5, 0, 0, 6, 0), labels)
            floatArrayOf(-1f, -2f)
        }
        assertEquals(mapOf("九点" to -1f, "酒" to -2f), model.scores("明𠮷点", listOf("九点", "酒", "未知")))
    }

    @Test fun excludesSpecialTokensAndStopsAtEos() {
        val model = CharacterModel(tokens, 6) { ids, rows, labels ->
            assertEquals(1, rows)
            assertEquals(2L, ids.first())
            assertTrue(labels.isEmpty())
            FloatArray(tokens.size).apply {
                this[if (ids.last() == 4L) 5 else 3] = 10f
                this[4] = 4f
                this[6] = 3f
                this[8] = 2f
            }
        }
        assertEquals(listOf("九点", "酒", "𠮷"), model.predict("", true))
        assertEquals(listOf("九", "酒", "𠮷"), model.predict("", false))
    }

    @Test fun eightCommonHanPredictionsReplaceRareGlyphsWithoutInsertingPunctuation() {
        val common = listOf("是", "设", "运", "新", "数", "的", "可", "电", "线")
        val vocab = tokens.take(4) + common + listOf("，", "∅", "ℤ", "ệ") +
            List(3500) { (0x6000 + it).toChar().toString() }.filterNot { it in common } + "呷"
        var calls = 0
        val model = CharacterModel(vocab, 64) { ids, _, _ ->
            calls++
            FloatArray(vocab.size) { -25f }.apply {
                if (ids.last().toInt() == vocab.indexOf("，")) {
                    common.indices.forEach { this[4 + it] = 10f - it / 10f }
                } else {
                    this[vocab.indexOf("∅")] = 10f
                    this[vocab.indexOf("ℤ")] = 9f
                    this[vocab.indexOf("ệ")] = 8f
                    this[vocab.indexOf("呷")] = 9.9f
                }
            }
        }
        assertEquals(common.take(8), model.predict("测试一下", false))
        assertEquals(2, calls)
    }

    @Test fun skipsUnreliablePredictionsAndUnverifiedRepeatedCharacters() {
        val vocab = tokens + listOf("ℤ", "ệ", "，")
        val invalid = CharacterModel(vocab, 6) { _, _, _ ->
            FloatArray(vocab.size).apply { this[vocab.indexOf("ℤ")] = 10f }
        }
        assertTrue(invalid.predict("测试一下", true).isEmpty())
        val repeat = CharacterModel(vocab, 6) { _, _, _ ->
            FloatArray(vocab.size).apply { this[4] = 10f }
        }
        assertEquals(listOf("九"), repeat.predict("测试一下", true, { false }))
    }

    @Test fun phraseMustBeACompleteFrequentEntryAndBudgetIsBounded() {
        val vocab = tokens.take(4) + "新功能看看".toList().distinct().map { it.toString() }
        var calls = 0
        val model = CharacterModel(vocab, 12) { ids, _, _ ->
            calls++
            FloatArray(vocab.size) { -20f }.apply {
                when (ids.last().toInt()) {
                    4 -> this[5] = 10f
                    5 -> this[6] = 10f
                    7 -> this[7] = 10f
                    else -> { this[4] = 9f; this[7] = 8f }
                }
            }
        }
        assertEquals(listOf("新功能", "看看"), model.predict("测试一下", true, { it in listOf("新功能", "看看") }))
        assertTrue(calls <= 13)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateTokens() {
        CharacterModel(tokens + "点", 8) { _, _, _ -> error("unexpected inference") }
    }
}
