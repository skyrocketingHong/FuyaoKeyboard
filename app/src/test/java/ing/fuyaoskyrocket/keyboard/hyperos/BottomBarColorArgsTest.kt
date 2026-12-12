/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.hyperos

import org.junit.Assert
import org.junit.Test

class BottomBarColorArgsTest {

    @Test
    fun darkBackground() {
        val args = bottomBarColorArgs(0xFF18191B.toInt(), transparent = false)
        Assert.assertTrue(args.flag)
        Assert.assertEquals(0xFF18191B.toInt(), args.background)
        Assert.assertEquals(0xFFE7E6E4.toInt(), args.inverseOpaque)
        Assert.assertEquals(0x66E7E6E4.toInt(), args.inverseTranslucent)
    }

    @Test
    fun lightBackground() {
        val args = bottomBarColorArgs(0xFFE5E6E7.toInt(), transparent = false)
        Assert.assertTrue(args.flag)
        Assert.assertEquals(0xFFE5E6E7.toInt(), args.background)
        Assert.assertEquals(0xFF1A1918.toInt(), args.inverseOpaque)
        Assert.assertEquals(0x661A1918.toInt(), args.inverseTranslucent)
    }

    @Test
    fun inverseColorsIgnoreTheBackgroundAlpha() {
        val args = bottomBarColorArgs(0x80223344.toInt(), transparent = false)
        Assert.assertEquals(0x80223344.toInt(), args.background)
        Assert.assertEquals(0xFFDDCCBB.toInt(), args.inverseOpaque)
        Assert.assertEquals(0x66DDCCBB, args.inverseTranslucent)
    }

    @Test
    fun transparentBarCarriesNoColor() {
        Assert.assertEquals(
            BottomBarColorArgs(true, 0, 0, 0),
            bottomBarColorArgs(0xFF18191B.toInt(), transparent = true)
        )
    }

    @Test
    fun phraseThemeFollowsTheKeyboardTheme() {
        Assert.assertEquals(2, phraseThemeArg(isDark = true))
        Assert.assertEquals(1, phraseThemeArg(isDark = false))
    }
}
