/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.keyboard.AlphabetKey
import ing.fuyaoskyrocket.keyboard.input.keyboard.CapsKey
import ing.fuyaoskyrocket.keyboard.input.keyboard.InputProfile
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardLayouts
import ing.fuyaoskyrocket.keyboard.input.keyboard.LangSwitchBehavior
import ing.fuyaoskyrocket.keyboard.input.keyboard.ReturnKey
import ing.fuyaoskyrocket.keyboard.input.keyboard.FuyaoKeySwipe
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.SymbolKey
import ing.fuyaoskyrocket.keyboard.input.keyboard.NumPadKey
import ing.fuyaoskyrocket.keyboard.input.keyboard.SwipeSymbolDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuyaoKeySwipeTest {
    @Test fun englishSwipesUseAsciiAndLiteralReturnDoesNotRepeatItself() {
        val rows = KeyboardLayouts.letters(LangSwitchBehavior.ToggleActivate, true) +
            KeyboardLayouts.numbers(false) + KeyboardLayouts.numbers(true)
        for (key in rows.flatten()) {
            val swipe = FuyaoKeySwipe.forKey(key, InputProfile.English) ?: continue
            for (action in listOf(swipe.up, swipe.down)) {
                when (action) {
                    is KeyAction.CharacterAction -> assertTrue(action.act.all { it.code < 128 })
                    is KeyAction.CommitAction -> assertTrue(action.text.all { it.code < 128 })
                    else -> Unit
                }
            }
        }
        assertEquals(KeyAction.CommitAction("."), FuyaoKeySwipe.forKey(SymbolKey(","), InputProfile.English)?.up)
        assertNull(FuyaoKeySwipe.forKey(ReturnKey(), enterIsLiteral = true))
        assertEquals(KeyAction.Enter, FuyaoKeySwipe.forKey(ReturnKey(), enterIsLiteral = false)?.up)
    }

    @Test fun verticalFlickUsesFinalDisplacementAndRejectsHorizontalPaging() {
        assertEquals(-1, FuyaoKeySwipe.direction(3f, -18f, 18f))
        assertEquals(1, FuyaoKeySwipe.direction(-2f, 22f, 18f))
        assertEquals(0, FuyaoKeySwipe.direction(1f, -5f, 18f))
        assertEquals(0, FuyaoKeySwipe.direction(45f, -20f, 18f))
        assertEquals(KeyAction.CommitAction("《"), FuyaoKeySwipe.punctuation("，")?.up)
        assertEquals(KeyAction.CharacterAction("+"), FuyaoKeySwipe.punctuation("=")?.up)
        assertNull(FuyaoKeySwipe.punctuation("。")?.down)
    }

    @Test
    fun distinguishesRimeCharactersFromLiteralPunctuation() {
        val letter = checkNotNull(FuyaoKeySwipe.forKey(AlphabetKey("Q", "1")))
        assertEquals(KeyAction.CharacterAction("1"), letter.action(-1))
        assertEquals(KeyAction.CommitAction("\""), letter.action(1))
        assertNull(letter.action(0))
        val decimal = checkNotNull(FuyaoKeySwipe.forKey(AlphabetKey("X", ".")))
        assertEquals(KeyAction.CommitAction("."), decimal.action(-2))
        val comma = checkNotNull(FuyaoKeySwipe.forKey(SymbolKey(",")))
        assertEquals(KeyAction.CommitAction("。"), comma.action(-1))
        assertEquals(KeyAction.CommitAction("?"), comma.action(1))
    }

    @Test
    fun digitPadUsesChineseFinancialNumeralsAboveAndFullWidthBelow() {
        for (digit in 0..9) {
            val swipe = checkNotNull(FuyaoKeySwipe.forKey(NumPadKey(digit.toString(), 0xffb0 + digit)))
            assertEquals(KeyAction.CharacterAction("零壹贰叁肆伍陆柒捌玖"[digit].toString()), swipe.action(-1))
            assertEquals(KeyAction.CharacterAction(('０' + digit).toString()), swipe.action(1))
        }
        assertEquals(KeyAction.CharacterAction("="), FuyaoKeySwipe.forKey(NumPadKey("+", 0xffab))?.up)
        assertNull(FuyaoKeySwipe.forKey(NumPadKey("/", 0xffaf)))
    }

    @Test
    fun mapsEditingShortcutsAndPreservesLegacyDirections() {
        assertEquals(KeyAction.Copy, FuyaoKeySwipe.forKey(AlphabetKey("C", "#"))?.down)
        assertEquals(KeyAction.Paste, FuyaoKeySwipe.forKey(AlphabetKey("V", "、"))?.down)
        val shift = checkNotNull(FuyaoKeySwipe.forKey(CapsKey()))
        assertEquals(KeyAction.Tab, shift.up)
        assertEquals(KeyAction.Tab, shift.down)
        assertTrue(SwipeSymbolDirection.Up.checkY(-1))
        assertTrue(SwipeSymbolDirection.Down.checkY(1))
        assertFalse(SwipeSymbolDirection.Down.checkY(-1))
        assertFalse(SwipeSymbolDirection.Disabled.checkY(1))
    }
}
