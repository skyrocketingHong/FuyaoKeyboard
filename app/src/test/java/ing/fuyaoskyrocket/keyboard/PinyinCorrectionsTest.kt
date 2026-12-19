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
}
