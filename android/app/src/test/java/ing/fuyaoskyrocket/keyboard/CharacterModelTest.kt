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
            assertEquals(2L, ids.first())
            assertTrue(labels.isEmpty())
            if (rows > 1) {
                assertArrayEquals(longArrayOf(2, 4, 2, 6, 2, 8), ids)
                return@CharacterModel floatArrayOf(5f, 0.99f, 3f, 0.99f, 3f, 0.99f)
            }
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

    @Test fun sentenceEndOffersOnlyChinesePunctuationWithoutCommaRetry() {
        val vocab = tokens + listOf("，", "？", "?", "！", "!", "。", ".")
        for (end in listOf("<eos>", "？", "?", "！", "!", "。", ".")) {
            for (gap in listOf(2f, 6f)) {
                val model = CharacterModel(vocab, 16) { ids, _, _ ->
                    assertArrayEquals(longArrayOf(2, 4, 5), ids)
                    FloatArray(vocab.size) { -20f }.apply {
                        this[vocab.indexOf(end)] = gap
                        this[6] = 0f
                    }
                }
                val mark = when (end) {
                    "？", "?" -> "？"
                    "！", "!" -> "！"
                    else -> "。"
                }
                assertEquals(listOf(mark), model.predict("九点", false))
                assertEquals(listOf(mark), model.predict("九点", true))
            }
        }
    }

    @Test fun stopTokenUsesSentenceContextAndNeverOffersAnEnglishCompletion() {
        val vocab = tokens + listOf("吗", "！", "。")
        val model = CharacterModel(vocab, 16) { _, _, _ ->
            FloatArray(vocab.size) { -20f }.apply {
                this[3] = 9f
                this[vocab.indexOf("！")] = 5f
            }
        }
        assertEquals(listOf("！"), model.predict("九点", true))
        val mark = model.predictions("九点吗", true)
        assertEquals(listOf("？"), orderPredictions(mark, "app") { error("unexpected ranking") })
        assertTrue(model.predict("九点！", true).isEmpty())
        assertFalse(canPredictAfter("？"))
    }

    @Test fun mixedBoundaryKeepsAStrongTextAlternativeWithoutDiscardingTheMark() {
        val vocab = MutableList(16384) { "<$it>" }.apply {
            tokens.take(4).forEachIndexed { i, token -> this[i] = token }
            repeat(256) { this[128 + it] = "<0x" + it.toString(16).uppercase().padStart(2, '0') + ">" }
            this[384] = "？"
            this[385] = "明"
            this[386] = "天"
            this[387] = "还能"
        }
        val codec = HybridCodec(vocab, List(vocab.size) { 100 }, listOf("ming"))
        var markScore = 0.25f
        var stop = 0.2f
        var winner = 384
        val model = CharacterModel(vocab, 256, codec = codec, draft = { FloatArray(34).apply { this[32] = stop } }) { _, rows, _ ->
            if (rows == 1) FloatArray(vocab.size) { -30f }.apply {
                this[winner] = markScore
                this[386] = 0f
                this[387] = -0.1f
            } else FloatArray(rows * 2).apply { repeat(rows) { this[2 * it] = 3f } }
        }
        val mixed = model.predictions("明", true)
        assertEquals(listOf("？", "天", "还能"), orderPredictions(mixed, "app") { 0.0 })
        assertEquals(listOf("？", "还能", "天"), orderContinuations(mixed, null,
            listOf(Recall("还能", true, 3), Recall("不会", false, 5)),
            mapOf("还能" to -1f, "不会" to -0.1f)) { 0.0 })
        assertTrue(model.predict("明？", true).isEmpty())
        stop = 0.9f
        assertEquals(listOf("？"), model.predict("明", true))
        stop = 0.1f
        markScore = 1f
        assertEquals(listOf("？"), model.predict("明", true))
        winner = 3
        markScore = 0.2f
        assertEquals(listOf("？"), model.predict("明", true))
    }

    @Test fun aLowerRankedQuestionMarkDoesNotHideTheNextWord() {
        val vocab = tokens + listOf("？", "，")
        val model = CharacterModel(vocab, 16) { _, _, _ ->
            FloatArray(vocab.size) { -20f }.apply {
                this[5] = 2f
                this[vocab.indexOf("？")] = 1f
            }
        }
        assertEquals(listOf("点"), model.predict("九", false))
    }

    @Test fun sixteenCommonHanPredictionsReplaceRareGlyphsWithoutInsertingPunctuation() {
        val common = listOf("是", "设", "运", "新", "数", "的", "可", "电", "线", "上", "下", "手", "机", "会", "用", "能", "吗")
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
        assertEquals(common.take(16), model.predict("测试一下", false))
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
        val batches = mutableListOf<Int>()
        val model = CharacterModel(vocab, 12) { ids, rows, _ ->
            batches += rows
            if (rows == 1) {
                FloatArray(vocab.size) { -20f }.apply {
                    if (ids.last() == 6L) this[3] = 10f else { this[4] = 9f; this[7] = 8f }
                }
            } else {
                assertEquals(2, rows)
                assertEquals(7L, ids.last())
                val tail = ids[ids.size / rows - 1]
                floatArrayOf(tail + 1f, 1f, 7f, 1f)
            }
        }
        assertEquals(listOf("新功能", "看看"), model.predict("测试一下", true, { it in listOf("新功能", "看看") }))
        assertEquals(listOf(1, 2, 2, 1), batches)
    }

    @Test fun batchesAllEightHeadsAndLimitsWorkOnLongContexts() {
        val common = "你我他们都爱学习".map(Char::toString)
        val vocab = tokens.take(4) + common + "了" + "吗"
        for (size in listOf(4, 64)) {
            val batches = mutableListOf<Int>()
            val model = CharacterModel(vocab, 64) { ids, rows, labels ->
                batches += rows
                assertTrue(labels.isEmpty())
                if (rows == 1) {
                    FloatArray(vocab.size) { if (it in 4..11) 10f else -10f }
                } else {
                    assertEquals(minOf(size + batches.size, 64) * rows, ids.size)
                    val second = ids.last() == 12L
                    FloatArray(2 * rows) { if (it % 2 == 1) 0.9f else if (second) 13f else 12f }
                }
            }
            val words = model.predict("我".repeat(size), true, { true })
            assertEquals(common.mapIndexed { i, word -> word + if (i < 4) "了吗" else "了" }, words)
            assertEquals(if (size == 4) listOf(1, 8, 4) else listOf(1, 4, 4, 4), batches)
        }
    }

    @Test fun rejectsInvalidBatchedWinners() {
        for (bad in listOf(floatArrayOf(4f), floatArrayOf(4.5f, 1f, 3f, 1f),
            floatArrayOf(4f, Float.NaN, 3f, 1f), floatArrayOf(9f, 1f, 3f, 1f))) {
            val model = CharacterModel(tokens, 8) { _, rows, _ ->
                if (rows == 1) FloatArray(tokens.size) { if (it in 4..5) 10f else -10f }
                else bad
            }
            assertThrows(IllegalArgumentException::class.java) { model.predict("", true) }
        }
    }

    @Test fun confirmsQuestionEndingsWithoutInventingOrOverrunningTheWord() {
        val vocab = tokens.take(4) + "是有要不没我".map(Char::toString)
        val known = setOf("是不", "有没", "要不", "是不是", "有没有", "是不是我")
        var calls = 0
        val model = CharacterModel(vocab, 12) { _, rows, _ ->
            when (++calls) {
                1 -> FloatArray(vocab.size) { if (it in 4..6) 10f else -10f }
                2 -> floatArrayOf(7f, 0.3f, 8f, 0.2f, 7f, 0.3f)
                3 -> floatArrayOf(4f, 0.9f, 5f, 0.9f, 3f, 0.9f)
                else -> error("unexpected extension of $rows rows")
            }
        }
        assertEquals(listOf("是不是", "有没有", "要不"), model.predict("看看", true, known::contains))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateTokens() {
        CharacterModel(tokens + "点", 8) { _, _, _ -> error("unexpected inference") }
    }

    @Test fun rightContextTargetsOnlyTheOriginalSuffix() {
        val model = CharacterModel(tokens,12) { input,rows,labels ->
            assertEquals(3,rows)
            assertArrayEquals(longArrayOf(2,6,0,0, 2,6,4,0, 2,6,6,7), input)
            assertArrayEquals(intArrayOf(0,5,0,0, 0,0,5,0, 0,0,0,5),labels)
            floatArrayOf(-2f,-0.1f,-3f)
        }
        val words = listOf("九","酒店")
        val gains = model.insertionGains(CursorText("酒","点"),words) {}
        assertEquals(listOf("九"),refinePredictions(words,"点",gains))
        assertEquals(words,refinePredictions(words,"",emptyMap()))
        assertTrue(refinePredictions(listOf("点"),"点",mapOf("点" to 1.0)).isEmpty())
        assertTrue(model.insertionGains(CursorText("酒",""),words) {}.isEmpty())
        assertEquals("九",clipContext("九𠮷",2,false))
        assertEquals("点",clipContext("𠮷点",2,true))
    }

    @Test fun suffixFailureDoesNotDropLeftResultsOrForceAnInsertion() {
        val fallback = CharacterModel(tokens,12) { _,_,_ -> error("backend unavailable") }
        val cursor = CursorText("九","点")
        val words = listOf("九","酒店")
        assertEquals(words,refinePredictions(words,cursor.right,fallback.insertionGains(cursor,words) {}))
        assertTrue(refinePredictions(words,cursor.right,mapOf("九" to -1.0,"酒店" to 0.0)).isEmpty())
    }
}
