// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditBackground
import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditMode
import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditStyle
import ing.fuyaoskyrocket.keyboard.input.preedit.preeditCaret
import ing.fuyaoskyrocket.keyboard.input.preedit.sideMargin
import org.junit.Assert.assertEquals
import org.junit.Test

class PreeditStyleTest {
    @Test fun outerMarginIsIndependentOfTextPaddingAndFitsNarrowWindows() {
        val style = PreeditStyle(PreeditBackground.Theme, 12, 12, 16, 14, 8)
        for (mode in PreeditMode.entries) {
            val row = style.copy(mode = mode)
            assertEquals(16, row.sideMargin(720, 2f, 32f))
            assertEquals(0, row.copy(insetDp = 0).sideMargin(720, 2f, 32f))
            assertEquals(4, row.copy(insetDp = 72).sideMargin(56, 1f, 16f))
        }
    }
    @Test fun editsExcludeAuxiliaryTextAndUseRawUtf8Offsets() {
        val text = "ni hao"
        assertEquals(2, ing.fuyaoskyrocket.keyboard.input.preedit.preeditHit(text, 5, 2, 4))
        assertEquals(3, ing.fuyaoskyrocket.keyboard.input.preedit.preeditHit("a😀b", 5, 0, 1))
        assertEquals(2, ing.fuyaoskyrocket.keyboard.core.rawCaretBytes(text, "nihao", 3))
        assertEquals(4, ing.fuyaoskyrocket.keyboard.core.rawCaretBytes(text, "nihao", 5))
        assertEquals(2, ing.fuyaoskyrocket.keyboard.core.rawCaretBytes("你hao", "nihao", 1))
        assertEquals(7, ing.fuyaoskyrocket.keyboard.core.rawCaretBytes("你😀b", "你😀b", 2))
    }

    @Test fun localBlurOnlyBelongsToFloatingSurfaces() {
        val style = PreeditStyle(PreeditBackground.Light, 16, 18, 16, 14, 8)
        assertEquals(PreeditMode.Floating, style.mode)
        assertEquals(24, style.localBlurDp)
        assertEquals(0, style.copy(blurDp = -1).localBlurDp)
        assertEquals(96, style.copy(blurDp = 400).localBlurDp)
        assertEquals(0, style.copy(background = PreeditBackground.None).localBlurDp)
        val integrated = style.copy(mode = PreeditMode.Integrated)
        assertEquals(0, integrated.localBlurDp)
        assertEquals(0, integrated.alpha)
        assertEquals(style, integrated.copy(mode = PreeditMode.Floating))
    }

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
