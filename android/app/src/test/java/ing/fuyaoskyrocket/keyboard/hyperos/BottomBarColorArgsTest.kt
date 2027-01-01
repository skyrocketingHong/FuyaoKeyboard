/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.hyperos

import ing.fuyaoskyrocket.keyboard.input.ImeBarMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomBarColorArgsTest {
    @Test
    fun darkPanelUsesTheThemeForegroundEvenIfTheInkWasTranslucent() {
        val args = bottomBarColorArgs(0xff18191b.toInt(), 0x33e8e9ec, ImeBarMode.Hardware)
        assertTrue(args.flag)
        assertEquals(0xff18191b.toInt(), args.background)
        assertEquals(0xffe8e9ec.toInt(), args.foreground)
        assertEquals(0xb8e8e9ec.toInt(), args.secondary)
    }

    @Test
    fun floatingReleasesTheVendorBarAndDockingRestoresItsButtons() {
        val floating = bottomBarColorArgs(-1, 0xff000000.toInt(), ImeBarMode.Floating)
        assertEquals(BottomBarColorArgs(false, 0, 0, 0), floating)
        val docked = bottomBarColorArgs(-1, 0xff000000.toInt(), ImeBarMode.Docked)
        assertTrue(docked.flag)
        assertEquals(0, docked.background)
        assertEquals(0xff000000.toInt(), docked.foreground)
    }

    @Test
    fun transparentBackgroundNeverMakesTheSystemButtonsTransparent() {
        for ((panel, icon) in listOf(0xfff8f8f8.toInt() to 0xff252526.toInt(), 0xff232628.toInt() to -1)) {
            val args = bottomBarColorArgs(panel, icon, ImeBarMode.Docked)
            assertEquals(0, args.background)
            assertEquals(icon, args.foreground)
            assertEquals(255, args.foreground ushr 24)
            assertTrue(args.secondary ushr 24 >= 184)
        }
    }

    @Test
    fun lowContrastCustomColorsUseBlackOrWhite() {
        assertEquals(0xff000000.toInt(), bottomBarColorArgs(0xff808080.toInt(), 0xff808080.toInt(), ImeBarMode.Docked).foreground)
        assertEquals(0xffffffff.toInt(), bottomBarColorArgs(0xff222222.toInt(), 0xff262626.toInt(), ImeBarMode.Docked).foreground)
    }

    @Test
    fun phraseThemeFollowsTheKeyboardTheme() {
        assertEquals(2, phraseThemeArg(isDark = true))
        assertEquals(1, phraseThemeArg(isDark = false))
    }
}
