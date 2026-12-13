// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.input.bar.ui.toolbarSlots
import ing.fuyaoskyrocket.keyboard.input.fitLabelScale
import ing.fuyaoskyrocket.keyboard.input.keyboard.*
import org.junit.Assert.*
import org.junit.Test

class KeyControlsTest {
    @Test fun numberPadKeepsExplicitBasesThroughOrdinaryZoom() {
        for ((rows, digit, operator) in listOf(Triple(NumberKeyboard.Layout, 24f, 20f),
            Triple(NumberKeyboard.LandscapeLayout, 20f, 18f))) {
            rows.flatten().filter { it is NumPadKey || it is SymbolKey }.forEach {
                val face = it.appearance as KeyDef.Appearance.Text
                assertTrue(face.explicitBaseSize)
                assertEquals(if (face.displayText.single().isDigit()) digit else operator, face.textSize, 0f)
                for (scale in listOf(.6f, 1f, 1.2f, 1.4f)) {
                    val size = face.textSize * scale
                    assertEquals(1f, fitLabelScale(44, 40, size * .7f, size), 0f)
                }
            }
        }
        assertTrue(hintLayout(100, 180, 63f, 3f, .7f).height < hintLayout(100, 180, 63f, 3f, 1.5f).height)
    }

    @Test fun toolbarSharesAllPixelsIncludingAnchors() {
        for (count in 0..9) for (width in 90..720) {
            val slots = toolbarSlots(width, count, 44)
            assertEquals(count + 2, slots.size)
            if (width < slots.size * 44) assertTrue(slots.all { it == 44 })
            else {
                assertEquals(width, slots.sum())
                assertTrue(slots.min() >= 44 && slots.max() - slots.min() <= 1)
            }
        }
        assertArrayEquals(IntArray(6) { 60 }, toolbarSlots(360, 4, 44))
        assertArrayEquals(IntArray(5) { 72 }, toolbarSlots(360, 3, 44))
    }

    @Test fun languageKeyMatchesItsActionAndReturnsWidthToSpace() {
        val keyboard = java.io.File("src/main/java/ing/fuyaoskyrocket/keyboard/data/prefs/AppPrefs.kt").readText()
        assertTrue(keyboard.contains("show_lang_switch_key\", true)"))
        assertEquals(.4f, appleSpaceWidth(false), .0001f)
        for (skin in KeyboardSkin.entries) for (action in LangSwitchBehavior.entries) {
            val row = TextKeyboard.layoutFor(skin, action).last()
            val key = row[row.lastIndex - 1]
            assertTrue(row[row.lastIndex - 2] is SpaceKey && key is LanguageKey)
            assertEquals(action == LangSwitchBehavior.ToggleActivate, key.appearance is KeyDef.Appearance.Text)
            val press = key.behaviors.filterIsInstance<KeyDef.Behavior.Press>().single()
            assertEquals(if (action == LangSwitchBehavior.ToggleActivate) KeyAction.ToggleAscii else KeyAction.LangSwitchAction, press.action)
            assertTrue(key.behaviors.any { it is KeyDef.Behavior.LongPress && it.action == KeyAction.ShowInputMethodPickerAction })
        }
    }
}
