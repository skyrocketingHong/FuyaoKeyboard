// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.lm.PinyinLexicon
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PinyinCorrectionsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun PinyinLexicon.Repairs.display(native: List<String>, paths: List<String>, bonus: (String) -> Double) =
        display(shortlist(native, paths, bonus), native, paths, "", "", emptyMap(), bonus)

    private fun dictionary(vararg rows: String): PinyinLexicon {
        val dir = temp.newFolder()
        dir.resolve("cn_dicts").mkdir()
        dir.resolve("cn_dicts/base.dict.yaml").writeText(rows.joinToString("\n", postfix = "\n"))
        return PinyinLexicon.load(dir)
    }

    @Test fun considersEveryTouchingLetterOnTheStaggeredKeyboard() {
        val dict = dictionary("是\tshi\t500")
        for (neighbour in "gyujvbn") {
            assertEquals("h beside $neighbour", listOf("是"), dict.corrections("s${neighbour}i"))
        }
        assertTrue(dict.corrections("swi").isEmpty())
        assertTrue(dict.corrections("spi").isEmpty())
    }

    @Test fun shortInvalidSyllablesCanReachEdgeKeysWithoutWrappingRows() {
        for ((key, adjacent) in mapOf('q' to "wa", 'p' to "ol", 'z' to "asdx", 'm' to "njkl")) {
            val dict = dictionary("字\t${key}i\t500")
            for (typed in 'a'..'z') {
                assertEquals("$typed beside $key", typed in adjacent, "字" in dict.corrections("${typed}i"))
            }
        }
    }

    @Test fun rejectsNonlettersAndProtectsAnExactSyllable() {
        val dict = dictionary("你\tni\t100", "努\tnu\t9999")
        for (raw in listOf("", "n", "ni", "n1", "n'", "Nf", "你")) {
            assertTrue(raw, dict.corrections(raw).isEmpty())
        }
    }

    @Test fun aPopularPhraseCannotCrowdOutEveryCharacterForAnotherNeighbour() {
        val phrases = "一二三四五六七八九十".map { "词$it\tju an\t100000" }
        val dict = dictionary(*phrases.toTypedArray(), "卷\tjuan\t500", "捐\tjuan\t300", "宽\tkuan\t50")
        val words = dict.corrections("iuan").take(PinyinLexicon.CORRECTION_LIMIT)
        assertEquals(8, words.size)
        assertTrue("卷" in words && "宽" in words)
        assertFalse("捐" in words)
        assertEquals("词一", words.first())
    }

    @Test fun aSingleNeighbourCanRepairAnyWordInACompleteSentence() {
        val dict = dictionary("我们\two men\t1800", "中国\tzhong guo\t500",
            "中国\tzhong guo\t300", "测试\tce shi\t600", "一下\tyi xia\t700")
        val expected = listOf("我们中国测试一下")
        for (raw in listOf("womejzhongguoceshiyixia", "womenzhomgguoceshiyixia", "womenzhongguoceshiyixiq")) {
            assertEquals(raw, expected, dict.corrections(raw))
        }
        assertTrue(dict.corrections("womejzhomgguoceshiyixia").isEmpty())
        assertTrue(dict.corrections("womenzhomgguoceshiyixiaq").isEmpty())
        assertTrue(dict.corrections("zhonggua").isEmpty())
        assertEquals(listOf("中国".repeat(10)), dict.corrections("zhongguo".repeat(9) + "zhonggup"))
        assertTrue(dict.corrections("zhongguo".repeat(10) + "p").isEmpty())
    }

    @Test fun smallFrequencyDifferencesDoNotDisplaceAValidSpelling() {
        val dict = dictionary("测试\tce shi\t500807", "的是\tde shi\t502222", "你搞\tni gao\t9350", "你好\tni hao\t332885")
        assertTrue(dict.corrections("ceshi").isEmpty())
        assertTrue("你好" in dict.corrections("nigao"))
    }

    @Test fun decodingHonoursCancellation() {
        val dict = dictionary("中国\tzhong guo\t500")
        assertThrows(CancellationException::class.java) {
            dict.corrections("zhomgguo") { throw CancellationException() }
        }
    }

    @Test fun longSentencesRepairLocalInsertDeleteRepeatAndSwapWithOneEdit() {
        val dict = dictionary("我们\two men\t2000", "中国\tzhong guo\t8000", "测试\tce shi\t9000", "一下\tyi xia\t3000")
        for ((code, pattern) in listOf("zhonggo" to ">u", "zhonggzuo" to "z>", "zhongguuo" to "uu>u",
            "zhongugo" to "ug>gu", "zhomgguo" to "m>n")) {
            val repair = dict.repairs("women${code}ceshiyixia").recalled.first()
            assertEquals("我们中国测试一下", repair.text)
            assertEquals(pattern, repair.pattern)
        }
    }

    @Test fun hidesStrongNativeMatchesAndPartialCodesWithoutDiscardingRecall() {
        val dict = dictionary("你搞\tni gao\t9350", "你好\tni hao\t332885", "你\tni\t500", "好\thao\t600")
        val exact = dict.repairs("nigao")
        assertTrue(exact.recalled.any { it.text == "你好" })
        assertTrue(exact.display(emptyList(), emptyList()) { 0.0 }.isEmpty())
        assertEquals(PinyinLexicon.Spelling.Incomplete, dict.repairs("nih").spelling)
        assertTrue(dict.repairs("nih").display(emptyList(), emptyList()) { 0.0 }.isEmpty())
        assertTrue(dict.repairs("nibao").display(listOf("你好"), emptyList()) { 0.0 }.none { it.text == "你好" })
    }

    @Test fun avoidsSpeculativeCorrectionsForFullySegmentedWords() {
        val dict = dictionary("你\tni\t6000", "搞\tgao\t1000", "你好\tni hao\t300000", "政\tzheng\t9000")
        val valid = dict.repairs("nigao")
        assertEquals(PinyinLexicon.Spelling.Ambiguous, valid.spelling)
        assertTrue(valid.display(listOf("你搞"), emptyList()) { 0.0 }.isEmpty())
        assertEquals("你好", valid.display(listOf("你搞"), emptyList()) { 1.0 }.first().text)
        assertTrue("政" in dict.corrections("zzheng"))
    }

    @Test fun acceptAndRejectAdjustEditCostsOnlyAfterEligibilityChecks() {
        val dict = dictionary("是\tshi\t500", "死\tsi\t450", "时\tshi\t200", "试\tshi\t100", "丝\tsi\t300")
        val result = dict.repairs("sui")
        assertTrue(result.recalled.any { it.pattern == "u>h" })
        assertTrue(result.display(emptyList(), emptyList()) { 0.0 }.size <= PinyinLexicon.CORRECTION_LIMIT)
    }

    @Test fun ambiguousEditsRequireModelAgreementOrStructuralEvidence() {
        val repair = PinyinLexicon.Repair("餐馆", "h>u", 5.0, false)
        val edits = PinyinLexicon.Repairs(PinyinLexicon.Spelling.Ambiguous, listOf(repair))
        fun display(context: String, corrected: Float) = edits.display(listOf(repair), listOf("藏汉"),
            emptyList(), "canghan", context, mapOf("藏汉" to -6f, "餐馆" to corrected)) { 0.0 }
        assertTrue(display("", -1f).isEmpty())
        assertTrue(display("搜一家", -5f).isEmpty())
        assertEquals("餐馆", display("搜一家", -1f).single().text)
        assertTrue(edits.shortlist(listOf("餐馆"), emptyList()) { 0.0 }.isEmpty())
    }
}
