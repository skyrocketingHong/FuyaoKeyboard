// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.data.clipboard.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.BitSet

class ClipboardSegmentsTest {
    private val nouns = lazy { File("src/main/res/raw/clipboard_nouns.bin").inputStream().use(::ClipboardNouns) }
    private fun quick(text: String) = quickParts(splitClipboard(text, false, nouns)).map { it.text }
    private fun digits(text: String) = quickParts(splitClipboard(text, false, nouns))
        .filter { it.kind == PartKind.Number }.map { it.text }

    @Test fun protectsAddressesBeforeSplittingWordsAndNumbers() {
        val input = "请访问https://example.org/a?q=42，邮件 foo+7@abc.com。编号0042"
        assertEquals(listOf("https://example.org/a?q=42", "foo+7@abc.com", "0042"), quick(input).take(3))
        assertEquals(listOf("0042"), digits(input))
        assertEquals(listOf("example.org/path", "https://test.org/wiki/A_(B)"),
            quick("example.org/path (https://test.org/wiki/A_(B)).").take(2))
        assertTrue(quick("https://example.org/a?id=002").isEmpty())
    }

    @Test fun preservesCodesAndLimitsDistinctSuggestions() {
        assertEquals(listOf("5", "15"), digits("已完成本轮修改，共5项，耗时15分钟"))
        assertEquals(listOf("3", "07"), digits("v3.07beta"))
        assertEquals(listOf("482910", "5"), digits("验证码 482910，5分钟有效"))
        assertEquals(listOf("0042", "１２"), digits("Code:0042 / １２"))
        assertEquals(listOf("5", "7", "3", "1", "02", "2"), quick("5,7 7 3 5 1 02 2 9"))
        assertEquals(listOf("123"), quick("123,123"))
        for (text in listOf("", "   ", "无数字", "123456", " \n00123\t")) assertTrue(digits(text).isEmpty())
    }

    @Test fun keepsCompoundNounsAndPrioritizesThem() {
        val text = "请到北京大学图书馆，机器人在变电站巡检"
        val names = splitClipboard(text, false, nouns).filter { it.kind == PartKind.Noun }.map { it.text }
        assertEquals(listOf("北京大学图书馆", "机器人", "变电站"), names)
        assertEquals(names, quick(text).take(names.size))
        assertEquals(listOf("北京大学", "图书馆"), quick("北京大学，图书馆"))
        assertEquals("example.org", quick("地址 example.org.").first())
    }

    @Test fun longMixedTextRetainsEveryNonBlankCharacter() {
        val line = "机器人 https://example.org/a?q=42，工程师 foo+7@abc.com 0042。"
        val text = line.repeat(400)
        val parts = splitClipboard(text, false, nouns)
        assertEquals(text.replace(" ", ""), parts.joinToString("") { it.text })
        assertTrue(parts.all { text.startsWith(it.text, it.start) })
    }

    @Test fun skipsSensitiveTextEntirely() {
        assertTrue(splitClipboard("敏感内容 OTP 482910 https://example.org", sensitive = true, nouns).isEmpty())
        assertFalse(nouns.isInitialized())
    }

    @Test fun preservesOrderDuplicatesAndGaps() {
        val source = "  one  two\nthree, one! "
        val parts = splitClipboard(source, false)
        fun selected(vararg indices: Int) = BitSet().apply { indices.forEach { set(it) } }
        assertEquals("one  two", selectedText(source, parts, selected(1, 0)))
        assertEquals("oneone", selectedText(source, parts, selected(4, 0)))
        assertEquals("two\nthree", selectedText(source, parts, selected(1, 2)))
        assertEquals(source, selectedText(source, parts, BitSet().apply { set(0, parts.size) }))
        assertEquals("", selectedText(source, parts, BitSet()))
        assertEquals(listOf("one", "two", "three"), quick(source))
    }
}
