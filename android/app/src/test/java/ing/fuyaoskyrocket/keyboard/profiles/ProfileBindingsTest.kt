// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.profiles

import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.input.keyboard.*
import ing.fuyaoskyrocket.keyboard.lm.SpellingAdapter
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ProfileBindingsTest {
    @Test fun normalizeLegacyBindingsAndPreserveExplicitTags() {
        for (tag in listOf("zhcnhans", "zh_CN_Hans", "zh-hans", "zh-CN", "zh-Hans-CN"))
            assertEquals("zh-Hans-CN", inputLanguageTag(tag))
        assertEquals("yue-Hant-HK", inputLanguageTag("yue"))
        assertEquals("ja-JP", inputLanguageTag("ja"))
        assertEquals("zh-Hant-TW", inputLanguageTag("zh-Hant"))
        assertEquals("de-AT", inputLanguageTag("de_at"))
        assertEquals("fr-CA", inputLanguageTag("fr-CA"))
        assertEquals("und", inputLanguageTag("und"))
        for (tag in listOf("zh--CN", "!", "en-x-private", "123", "", "x-private", "a".repeat(99)))
            assertNull(tag, inputLanguageTag(tag))
    }

    @Test fun layoutAndLanguageStayOrthogonalDuringRoundTrip() {
        for (source in listOf(KeyboardProfile("m", "Mandarin"), KeyboardProfile("r", "Rime", "fuyao_rime", "rime"))) {
            for (tag in listOf("zh-Hans-CN", "yue-Hant-HK", "ja-JP", "fr-CA")) {
                val next = source.copy(language = tag, layout = "nine").normalized()
                assertEquals(source.method, next.method)
                assertEquals(source.schemaId, next.schemaId)
                assertEquals(tag, next.language)
                assertEquals("nine", next.layout)
                assertEquals(tag == "zh-Hans-CN", next.supportsMandarinModel)
                assertEquals(next, Json.decodeFromString<KeyboardProfile>(Json.encodeToString(next)).normalized())
            }
        }
        val fly = KeyboardProfile("fly", "Flypy", method = "flypy", language = "zh-Hant-HK")
        assertTrue(fly.traditionalOutput)
        assertFalse(fly.copy(outputScript = "Hans").traditionalOutput)
        assertFalse(fly.copy(language = "zh-Hans-CN", outputScript = "Hant").supportsMandarinModel)
        assertFalse(fly.copy(method = "romaji", language = "zh-Hans-CN").supportsMandarinModel)
        val old = Json.decodeFromString<KeyboardProfile>("""{"id":"rime:test","name":"Test","schemaId":"test","method":"t9","language":"ja"}""").normalized()
        assertEquals("rime", old.method)
        assertEquals("nine", old.layout)
        assertEquals("ja-JP", old.language)
    }

    @Test fun nineKeysHaveEveryLetterExactlyOnceAndNeverReplaceTheNumericEditor() {
        for (layout in LandscapeLayout.entries) {
            val rows = nineKeyRows(layout)
            assertEquals(4, rows.size)
            for (i in 0..2) {
                val row = rows[i]
                val keys = row.left + row.center + row.right
                val groups = keys.mapNotNull { it.appearance as? NineKeyFace }
                assertEquals((1..3).map { it + i*3 }, groups.map { it.digit })
                for (group in groups.filterNot { it.digit == 1 }) {
                    assertEquals(group.digit.toString().repeat(group.displayText.length),
                        SpellingAdapter.digits(group.displayText.lowercase()))
                }
            }
            if (!layout.split) rows.forEach { row ->
                assertEquals(1f, row.left.sumOf { it.percentWidth.toDouble() }.toFloat(), .0001f)
            }
        }
        assertEquals(('A'..'Z').joinToString(""), phoneLetters.joinToString(""))
        val ime = InputMethodEntry("rime", "Name", "Japanese", "jp", "work", "ja-JP", "rime", "nine")
        assertEquals(InputProfile.Japanese, ime.profile())
        assertEquals(NineKeyKeyboard.Name, layoutForInput(ime, false))
        assertEquals(NumberKeyboard.Name, layoutForInput(ime, true))
        assertEquals(TextKeyboard.Name, layoutForInput(ime.copy(layout = "qwerty"), false))
        assertEquals(TextKeyboard.Name, layoutForInput(ime.copy(uniqueName = "keyboard-us"), false))
        assertFalse(ime.acceptsDigitCode)
        assertTrue(ime.copy(schemaId = "t9").acceptsDigitCode)
    }

    @Test fun keypadHonorsLanguageKeyPreferenceWithAndWithoutSplitHands() {
        for (layout in LandscapeLayout.entries) {
            val hidden = nineKeyRows(layout, false).last()
            val shown = nineKeyRows(layout, true).last()
            assertTrue((hidden.left + hidden.right).none { it is LanguageKey })
            assertEquals(1, (shown.left + shown.right).count { it is LanguageKey })
            for (row in listOf(hidden, shown)) {
                val keys = row.left + row.right
                assertEquals(1f, keys.sumOf { it.percentWidth.toDouble() }.toFloat(), .0001f)
                assertEquals(1, keys.count { it is SpaceKey })
            }
        }
    }

    @Test fun longPressFollowsToneSpellingAndNotTheLanguageLabel() {
        val entry = InputMethodEntry("rime", "Pinyin", schemaId = "fuyao_rime", method = "rime",
            language = "yue-Hant-HK", layout = "nine")
        assertFalse(entry.acceptsToneDigit(3))
        for (id in listOf("fuyao_jyutping", "jyut6ping3")) {
            val cantonese = entry.copy(schemaId = id, language = "en-US")
            assertTrue((1..6).all(cantonese::acceptsToneDigit))
            assertFalse(cantonese.acceptsToneDigit(7))
            assertFalse(cantonese.copy(uniqueName = "keyboard-us").acceptsToneDigit(2))
        }
        assertTrue(entry.copy(schemaId = "native:jyutping", method = "jyutping", language = "ja-JP")
            .acceptsToneDigit(5))
    }

    @Test fun decoderFollowsTheActualCodeAndPreservesLearningKeys() {
        val input = KeyboardProfile("work", "Work", layout = "nine")
        assertEquals("pinyin", input.method)
        assertEquals("pinyin", input.decoderMethod("nihao"))
        assertEquals("t9", input.decoderMethod("64426"))
        assertEquals("native:zh-Hans", input.learningDictionary)
        assertFalse("t9" in nativeMethods)
        assertEquals("pinyin", input.copy(layout = "qwerty").decoderMethod("64426"))
    }
}
