// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.data.prefs.parseSettingNumber
import ing.fuyaoskyrocket.keyboard.input.keyboard.maxKeyboardSidePaddingDp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingValueTest {
    @Test fun numericEditorAllowsBoundsAndRejectsIncompleteOrOverflowingInput() {
        for (bad in listOf("", "-", "1.1", "101", "-1", "2147483648", "NaN", "1e3")) {
            assertNull(parseSettingNumber(bad, 0, 100))
        }
        assertEquals(0, parseSettingNumber("0", 0, 100))
        assertEquals(100, parseSettingNumber(" 100 ", 0, 100))
        assertEquals(-10, parseSettingNumber("-10", -10, 10))
    }

    @Test fun sideInsetsAlwaysLeaveSpaceForKeysOnSmallAndLargeWindows() {
        for (width in 0..1800) {
            val side = maxKeyboardSidePaddingDp(width)
            assertTrue(side in 0..300)
            assertTrue(width - 2 * side >= minOf(280, width * 4 / 5))
        }
        assertEquals(60, maxKeyboardSidePaddingDp(400))
    }
}
