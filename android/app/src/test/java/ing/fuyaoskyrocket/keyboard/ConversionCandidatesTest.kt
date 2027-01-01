// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.core.*
import ing.fuyaoskyrocket.keyboard.lm.LocalOrder
import ing.fuyaoskyrocket.keyboard.lm.LocalWord
import ing.fuyaoskyrocket.keyboard.lm.ModelEditor
import ing.fuyaoskyrocket.keyboard.rime.RimeFrame
import org.junit.Assert.*
import org.junit.Test

class ConversionCandidatesTest {
    private fun frame(first: String = "一点五倍速", whole: Boolean = true, ascii: Boolean = false,
                      previous: Boolean = false, highlighted: Int = 0, schema: String = "third_party",
                      preedit: String = "code") = RimeFrame(
        "", preedit, preedit.length, schema, "Test", ascii, highlighted, previous, true,
        arrayOf(CandidateWord("1 ", first, ""), CandidateWord("2 ", "一点", ""),
            CandidateWord("3 ", "一", "")), true, whole
    )

    @Test fun onlyWholeFirstChineseCandidatesCanConsumeTheComposition() {
        assertEquals("一点五倍速", frame().conversionSource())
        assertNull(frame(whole = false).conversionSource())
        assertNull(frame(ascii = true).conversionSource())
        assertNull(frame(previous = true).conversionSource())
        assertNull(frame(highlighted = 1).conversionSource())
    }

    @Test fun onlyVerifiedPinyinAndExactT9UseRawFallbackAfterTheWholePhraseFails() {
        val digits = "9434269823478"
        val pinyin = "yidianwubeisu"
        fun fallback(input: RimeFrame, code: String, full: Boolean = false) =
            input.conversionResults(true, { code }, { full }) { text, raw ->
                if (raw) listOf(text) else emptyList()
            }
        val t9 = frame("字典序北区", schema = "t9", preedit = digits)
        assertEquals(listOf(digits), fallback(t9, digits))
        assertTrue(fallback(t9, "9434269823478a").isEmpty())
        assertTrue(fallback(frame(schema = "other_t9", preedit = digits), digits).isEmpty())
        assertTrue(fallback(frame(schema = "t9", whole = false), digits).isEmpty())
        val full = frame("一点五倍数", schema = "fuyao_rime", preedit = "yi dian wu bei su")
        assertEquals(listOf(pinyin), fallback(full, pinyin, true))
        assertTrue(fallback(full, digits, true).isEmpty())
        assertTrue(fallback(full, pinyin).isEmpty())
        assertEquals(listOf("1.5倍速"), t9.conversionResults(true, { error("no fallback") },
            { false }) { _, _ -> listOf("1.5倍速") })
        assertTrue(t9.conversionResults(false, { digits }, { false }) { _, _ -> error("disabled") }.isEmpty())
    }

    @Test fun conversionsPreserveNativeHardwareLabelsAndExpandedPaging() {
        val menu = frame().withConversions(null, listOf("1.5倍速", "1.5×", "1.5倍速", "一点", ""))!!
        assertFalse(menu.usesModel)
        assertEquals(listOf("一点五倍速", "1.5倍速", "1.5×", "一点", "一"), menu.words.map { it.text })
        assertEquals(listOf("1 ", "", "", "2 ", "3 "), menu.words.map { it.label })
        assertEquals(1, menu.engineIndex(3))
        assertNull(menu.engineIndex(1))
        assertTrue(menu.items[1].conversion)
        assertFalse(menu.canConfirmImplicitly(1))
        assertTrue(menu.canConfirmFirst)
        assertEquals(3, menu.keyIndex('2'.code, paged = true))
        assertEquals(listOf("一点", "一", "尾3", "尾4"), menu.page(3, 4) { offset, count ->
            Array(count) { CandidateWord("", "尾${it + offset}", "") }
        }.map { it.text })
        assertEquals(14, menu.engineIndex(16))
    }

    @Test fun asyncRankingAndManualChoicesDoNotPolluteLearning() {
        val input = frame("两百块")
        val ranked = LocalOrder(listOf(
            LocalWord(input.candidates[0], 0),
            LocalWord(CandidateWord("", "联想", ""), null, requiresTap = true),
            LocalWord(input.candidates[2], 2),
            LocalWord(input.candidates[1], 1)
        ), originals = 3)
        val menu = input.withConversions(ranked, listOf("200块钱", "联想", "贰佰元整"))!!
        assertTrue(menu.usesModel)
        assertEquals(listOf("两百块", "200块钱", "贰佰元整", "联想", "一", "一点"), menu.words.map { it.text })
        assertEquals(2, menu.engineIndex(4))
        assertEquals(3, menu.engineIndex(6))
        assertFalse(menu.items[3].conversion)
        val editor = ModelEditor().also { it.bind(true) }
        val event = RimeEvent.CommitStringEvent.Data("贰佰元整", -1, true, modelEditor = editor, conversion = true)
        assertNull(event.boundEditor)
        assertNull(event.learningTicket)
        assertSame(editor, event.copy(conversion = false).boundEditor)
    }

    @Test fun shortNumbersStayBehindOrdinaryWordsAndPredictionsStayUntouched() {
        val input = frame("两百")
        val extras = listOf("200", "贰佰")
        assertEquals(listOf("两百", "一点", "一", "200", "贰佰"),
            input.withConversions(null, extras)!!.words.map { it.text })
        val predictions = LocalOrder(listOf(LocalWord(input.candidates[0], null)), 0, predictions = true)
        assertSame(predictions, input.withConversions(predictions, extras))
        assertNull(input.withConversions(null, listOf("两百", "一点")))
    }
}
