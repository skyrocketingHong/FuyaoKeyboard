// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditBackground
import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditStyle
import ing.fuyaoskyrocket.keyboard.input.preedit.preeditCaret
import org.junit.Assert.assertEquals
import org.junit.Test

class PreeditStyleTest {
    @Test fun opacityFollowsTheSliderAndRemovingTheBackgroundKeepsItsSavedValue() {
        val style = PreeditStyle(PreeditBackground.Theme, 6, 12, 16, 12, 7)
        assertEquals(240, style.alpha)
        assertEquals(128, style.copy(transparency = 50).alpha)
        assertEquals(255, style.copy(transparency = -2).alpha)
        assertEquals(0, style.copy(transparency = 101).alpha)
        val clear = style.copy(background = PreeditBackground.None)
        assertEquals(0, clear.alpha)
        assertEquals(240, clear.copy(background = PreeditBackground.Dark).alpha)
    }

    @Test fun longPreeditTargetsItsCaretOrTheTailWithoutSplittingSurrogates() {
        val text = "pin yin ".repeat(160) + "😀"
        assertEquals(0, preeditCaret(text, 0))
        assertEquals(457, preeditCaret(text, 457))
        assertEquals(text.length - 2, preeditCaret(text, text.length - 1))
        assertEquals(text.length, preeditCaret(text, text.length))
        assertEquals(text.length, preeditCaret(text, -1))
        assertEquals(text.length, preeditCaret(text, text.length + 1))
        assertEquals(0, preeditCaret("", 0))
    }
}
