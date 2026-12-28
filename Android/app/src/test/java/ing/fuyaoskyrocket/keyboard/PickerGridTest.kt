// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.input.keyboard.FuyaoKeySwipe
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef
import ing.fuyaoskyrocket.keyboard.input.picker.*
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class PickerGridTest {
    @Test fun dockKeepsTwoCategoriesAndBothSystemActionsTappable() {
        val center = 360 - 2 * (56 + 12)
        for (back in listOf(44, 54)) {
            val fixed = back + 48 + 8
            assertTrue(canDockPicker(center, 44, fixed, 44))
            assertFalse(canDockPicker(fixed + 87, 48, fixed, 44))
            assertFalse(canDockPicker(center, 43, fixed, 44))
        }
        assertFalse(canDockPicker(center, 48, 44 + 44 + 44 + 48 + 8, 44))
    }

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
        assertEquals(38, PickerData.Symbol.size)
        assertEquals(9, PickerData.Emoji.size)
    }

    @Test fun everySymbolCategoryCanBeReachedWithAndWithoutRecents() {
        val categories = PickerData.Symbol
        assertEquals(categories.size, categories.distinctBy { it.first.title }.size)
        for ((category, items) in categories) {
            assertTrue(symbolMark(category.title, items.first()) in items)
            assertTrue(items.isNotEmpty())
            assertEquals(items.size, items.distinct().size)
            assertTrue(items.none { it.isBlank() || it.any(Char::isISOControl) })
        }
        for (rows in 3..4) for (recent in listOf(emptyList(), listOf("✓", "きゃ", "𝄞"))) {
            val grid = PickerGrid(listOf(recent) + categories.map { it.second.asList() }, rows)
            categories.forEachIndexed { i, (_, items) ->
                val first = grid.position(i + 1)
                assertEquals(0, first % rows)
                assertEquals(items.first(), grid.cells[first])
                assertEquals(items.first(), grid.representative(i + 1))
                if (i >= 2) assertEquals(i - 1, grid.category(grid.position(i - 1)))
                assertEquals(i + 1, grid.category(first + items.lastIndex))
            }
        }
    }

    @Test fun kanaIncludeHistoricAndSmallFormsWithoutSplittingSequences() {
        val symbols = PickerData.Symbol.flatMap { it.second.asList() }.toSet()
        for (range in listOf(0x3041..0x3096, 0x3099..0x30FF, 0x31F0..0x31FF, 0x32D0..0x32FE,
            0x3300..0x3357, 0xFF61..0xFF9F, 0x1AFF0..0x1AFF3, 0x1AFF5..0x1AFFB, 0x1AFFD..0x1AFFE,
            0x1B000..0x1B128, 0x1B150..0x1B152, 0x1B164..0x1B168, 0x1F200..0x1F202)) {
            for (point in range) assertTrue(String(Character.toChars(point)) in symbols)
        }
        for (point in listOf(0x1B132, 0x1B155, 0x1F213)) assertTrue(String(Character.toChars(point)) in symbols)
        for (value in listOf("ｶﾞ", "ﾊﾟ", "きゃ", "ヴォ", "ㇷ\u309A", "ǚ", "ㄩ", "∰", "⅞", "㎏", "₿", "𝄞")) {
            assertTrue(value in symbols)
            assertEquals(value, SymbolPickerPolicy.transform(value))
        }
    }

    @Test fun symbolDisplayHintsNeverReplaceTheOriginalCharacter() {
        val historic = String(Character.toChars(0x1B002))
        assertEquals("U+1B002", symbolLabel(historic) { false })
        assertEquals(historic, symbolLabel(historic) { true })
        assertEquals("◌\u3099", symbolLabel("\u3099") { true })
        assertEquals("ｶﾞ", symbolLabel("ｶﾞ") { false })
        assertEquals(historic, SymbolPickerPolicy.transform(historic))
    }

    @Test fun allBuiltinSequencesHaveOfflineKeywords() {
        val index = File("src/main/res/raw/emoji_keywords.tsv").useLines { EmojiKeywords(it) }
        val catalog = PickerData.Emoji.flatMap { it.second.asList() }
        assertEquals(1923, catalog.size)
        assertTrue(catalog.all(index::contains))
        assertTrue(index.search("流星", catalog).isNotEmpty())
    }

    @Test fun searchSwitchesRecoverTheRealSchemaAndKeepLocalChoices() {
        val english = InputMethodEntry("keyboard-us", "En")
        val numeric = InputMethodEntry("rime", "Rime", "九键", "t9")
        val japanese = numeric.copy(schemaName = "日本語", schemaId = "custom_jp")
        val changes = mutableListOf<InputMethodEntry>()
        val input = EmojiSearchInput(english, numeric) { changes.add(it) }
        input.toggle()
        assertEquals(numeric, input.entry)
        input.select(japanese)
        input.toggle()
        assertTrue(input.entry.ascii)
        input.toggle()
        assertEquals(listOf(numeric, japanese, english, japanese), changes)
        val unconfigured = EmojiSearchInput(english, null) { fail() }
        unconfigured.toggle()
        assertEquals(english, unconfigured.entry)
    }

    @Test fun translatedWordsOutrankRawAliasesWithoutLosingFallbacks() {
        val local = EmojiKeywords(sequenceOf("🐱\t猫", "🐶\t狗"))
        val aliases = EmojiKeywords(sequenceOf("🐶\tmao", "🐱\tmao cat"))
        val catalog = listOf("🐶", "🐱")
        assertEquals(listOf("🐱", "🐶"), emojiMatches("mao", listOf("猫", "猫"), catalog, local, aliases, emptyMap()))
        assertEquals(catalog, emojiMatches("mao", emptyList(), catalog, local, aliases, emptyMap()))
    }

    @Test fun localizedKeywordsFollowTheInputLanguage() {
        assertEquals("zh-Hans", emojiLocale(java.util.Locale.forLanguageTag("zh-CN")))
        assertEquals("zh-Hant", emojiLocale(java.util.Locale.forLanguageTag("zh-HK")))
        assertEquals("zh-Hans", emojiLocale(java.util.Locale.forLanguageTag("zh-Hans-TW")))
        assertEquals("ja", emojiLocale(java.util.Locale.forLanguageTag("ja-JP")))
        val file = File("src/main/res/raw/emoji_locales.tsv")
        val catalog = listOf("🚀", "🐒")
        for ((language, word) in listOf("ja" to "ロケット", "zh-Hant" to "火箭", "yue" to "火箭",
                "zh-Hans" to "火箭", "en" to "rocket", "de" to "Rakete", "und" to "rocket")) {
            val local = file.useLines { EmojiKeywords(localizedEmojiLines(it, language)) }
            assertEquals(listOf("🚀"), local.search(word, catalog))
        }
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
