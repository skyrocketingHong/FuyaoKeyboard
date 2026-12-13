// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.keyboard.FuyaoKeySwipe
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef
import ing.fuyaoskyrocket.keyboard.input.picker.*
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class PickerGridTest {
    @Test fun categoryStartsAtTheTopOfAColumnEvenAfterAddingRecents() {
        for (rows in 2..4) {
            val empty = PickerGrid(listOf(emptyList(), listOf("a", "b", "c"), listOf("x")), rows)
            assertEquals(1, empty.category(0))
            val data = PickerGrid(listOf(listOf("z"), listOf("a", "b", "c"), listOf("x")), rows)
            assertEquals(0, data.category(0))
            for (category in 0..2) {
                val start = data.position(category)
                assertEquals(0, start % rows)
                assertEquals(category, data.category(start))
                assertEquals(category, data.category(data.position(category, 999)))
            }
            assertEquals(listOf("z", "a", "b", "c", "x"), data.cells.filterNotNull())
        }
    }

    @Test fun keyboardModesChooseTheExpectedRowCount() {
        assertEquals(listOf(4, 4, 3), PickerWindow.Key.entries.map { pickerRows(it, false) })
        assertEquals(listOf(3, 3, 2), PickerWindow.Key.entries.map { pickerRows(it, true) })
        assertEquals(8, PickerData.Symbol.size)
        assertEquals(9, PickerData.Emoji.size)
    }

    @Test fun allBuiltinSequencesHaveOfflineKeywords() {
        val index = File("src/main/res/raw/emoji_keywords.tsv").useLines { EmojiKeywords(it) }
        val catalog = PickerData.Emoji.flatMap { it.second.asList() }
        assertEquals(1923, catalog.size)
        assertTrue(catalog.all(index::contains))
        assertTrue(index.search("流星", catalog).isNotEmpty())
    }

    @Test fun multilingualSubstringsUseOnlyAvailableEmoji() {
        val keywords = File("src/main/res/raw/emoji_keywords.tsv").useLines { EmojiKeywords(it) }
        val data = listOf("😂", "🚀", "❤️", "🇨🇳", "🐒", "👍")
        for (query in listOf("火箭", "huoj", "ROCKET", "huo jian")) {
            assertEquals(listOf("🚀"), keywords.search(query, data))
        }
        assertEquals(listOf("😂"), keywords.search("xiaoku", data))
        assertEquals(listOf("❤️"), keywords.search("爱心", data))
        assertEquals(listOf("🇨🇳"), keywords.search("zhongguo", data))
        assertEquals(listOf("👍"), keywords.search("thumbs up", data))
        assertEquals(data, keywords.search("", data))
        assertTrue(keywords.search("dog", data).isEmpty())
    }

    @Test fun symbolFlicksAndVariantsStayDistinctFromHorizontalDrags() {
        val swipe = checkNotNull(FuyaoKeySwipe.punctuation(","))
        assertNull(swipe.action(FuyaoKeySwipe.direction(42f, 25f, 18f)))
        assertEquals(KeyAction.CommitAction("。"), swipe.action(FuyaoKeySwipe.direction(5f, -25f, 18f)))
        assertEquals(KeyAction.CommitAction("?"), swipe.action(FuyaoKeySwipe.direction(2f, 26f, 18f)))
        assertTrue(SymbolPickerPolicy.popup("，") is KeyDef.Popup.Keyboard.Explicit)
    }
}
