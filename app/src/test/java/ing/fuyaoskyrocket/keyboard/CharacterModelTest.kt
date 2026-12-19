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

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateTokens() {
        CharacterModel(tokens + "点", 8) { _, _, _ -> error("unexpected inference") }
    }
}
