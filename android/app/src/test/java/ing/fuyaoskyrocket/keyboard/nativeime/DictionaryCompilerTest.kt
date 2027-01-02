// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DictionaryCompilerTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun mergesRunsDeduplicatesPerReadingAndSupportsEmptyLanguageRoots() = runBlocking {
        val writer = DictionaryCompiler(temp.newFolder(), "pinyin")
        repeat(33000) { writer.add(listOf("shi", "de"), "是的", 900) }
        writer.add(listOf("shi"), "是", 9100)
        writer.add(listOf("shi", "de"), "似的", 8000)
        writer.add(listOf("shi", "de"), "是的", 9500)
        writer.add(listOf("de"), "的", 13000)
        writer.add(listOf("a","i","zhu","shou"), "AI助手", 9100)
        val output = temp.newFile()
        writer.build(output)
        val dict = Dictionary.open(output, validate = true)
        assertEquals(5, dict.entries)
        assertTrue(dict.context("是", "的") > 0)
        val rows = NativeWordList.scan(dict, 0, "pinyin", "shide")
        assertEquals(2, rows.size)
        assertEquals(NativeLexiconEntry("是的", "shi de", 9500), rows[0])
        assertEquals("似的", rows[1].text)
        assertTrue(dict.children(1).isEmpty())
        assertEquals("AI助手", NativeWordList.scan(dict, 0, "pinyin", "AI")[0].text)
    }
}
