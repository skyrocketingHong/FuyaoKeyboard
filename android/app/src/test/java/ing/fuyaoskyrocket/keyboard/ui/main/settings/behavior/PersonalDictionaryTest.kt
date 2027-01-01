// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PersonalDictionaryTest {
    private fun block(start: Int) = List(64) {
        Triple((it + start).toString().padStart(4, '0'), "测试", 1L)
    }

    @Test fun searchAdvancesPastNonMatchingBatchesAndReachesTheEnd() = runBlocking {
        val cursors = mutableListOf<String>()
        val (words, next, more) = dictionaryPage("", " keyboard ") { cursor ->
            cursors += cursor
            if (cursor.isEmpty()) block(0) else listOf(Triple("0064", "Keyboard", 4L))
        }
        assertEquals(listOf("", "0063"), cursors)
        assertEquals(listOf("Keyboard"), words.map { it.second })
        assertEquals("0064", next)
        assertFalse(more)
    }

    @Test fun endOfListPreservesTheLastCursorAndNoMatchIsEmpty() = runBlocking {
        val (words, next, more) = dictionaryPage("", "") { block(0) }
        assertEquals(64, words.size)
        assertTrue(more)
        assertEquals(Triple(emptyList<Triple<String, String, Long>>(), next, false),
            dictionaryPage(next, "") { emptyList() })
        assertTrue(dictionaryPage("", "不存在") {
            if (it.isEmpty()) block(0) else emptyList()
        }.first.isEmpty())
    }

    @Test fun stalledCursorFailsInsteadOfSpinning() {
        assertThrows(IllegalStateException::class.java) {
            runBlocking { dictionaryPage("", "unmatched") { block(0) } }
        }
    }
}
