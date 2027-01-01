// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.lm.*
import org.junit.Assert.*
import org.junit.Test

class JointModelTest {
    private val vocab = listOf("<pad>", "<unk>", "<bos>", "<eos>", "开", "会", "始", "明", "天")

    @Test fun sameInitialCanOfferTwoCompletePhrasesWithinBudget() {
        var work = 0
        val model = CharacterModel(vocab, 128, { input ->
            assertEquals(530, input.size)
            assertEquals(27L, input[65])
            FloatArray(48)
        }) { ids, rows, _ ->
            if (ids.size / rows > 3) work += rows
            if (rows == 1) FloatArray(vocab.size) { -20f }.apply {
                if (ids.last() == 4L) {
                    this[5] = 10f
                    this[6] = 9.9f
                } else if (ids.last() == 8L) this[4] = 10f else this[3] = 10f
            } else FloatArray(rows * 6) { if (it % 2 == 0) 3f else 0.1f }
        }
        assertEquals(setOf("开会", "开始"), model.predict("明天", true, { true }).toSet())
        assertTrue(work in 1..12)
    }

    @Test fun rejectsUnrecalledListsAndDoesNotScoreUnknownTokens() {
        val model = CharacterModel(vocab, 128, { FloatArray(48) { Float.NaN } }) { _, _, _ -> error("unexpected") }
        val words = listOf("开会", "开始", "未知")
        val scores = mapOf("开会" to -4f, "开始" to -1f)
        val packed = JointInput.pack(model::encode, "明天", "kai", words, words, emptyMap(), emptyList(), emptyList(), scores)
        assertEquals(words.take(2), packed.words)
        assertEquals(11L, packed.values[66])
        assertEquals(-400L, packed.values[168])
        val output = FloatArray(48)
        output[1] = 5f
        assertFalse(JointDecision(packed, output, scores).accepts("开始", "开会"))
        output[1] = -5f
        assertTrue(JointDecision(packed, output, scores).accepts("开始", "开会"))
        assertThrows(IllegalArgumentException::class.java) { model.runJoint(packed) {} }
    }
}
