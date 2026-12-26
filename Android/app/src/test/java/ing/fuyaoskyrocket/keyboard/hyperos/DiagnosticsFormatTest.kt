/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.hyperos

import org.junit.Assert
import org.junit.Test

class DiagnosticsFormatTest {

    @Test
    fun valueOrNotSet() {
        Assert.assertEquals("1", formatValue("1"))
        Assert.assertEquals("OS3.0.5.1.WOACNXM", formatValue("OS3.0.5.1.WOACNXM"))
        Assert.assertEquals(NOT_SET, formatValue(null))
        Assert.assertEquals(NOT_SET, formatValue(""))
        Assert.assertEquals(NOT_SET, formatValue(" "))
    }

    @Test
    fun pixelsOrUnknown() {
        Assert.assertEquals("123 px", formatPx(123))
        Assert.assertEquals("0 px", formatPx(0))
        Assert.assertEquals(UNKNOWN, formatPx(null))
        Assert.assertEquals("2400 px / 132 px", formatPxPair(2400, 132))
        Assert.assertEquals(UNKNOWN, formatPxPair(2400, null))
        Assert.assertEquals(UNKNOWN, formatPxPair(null, 132))
    }

    @Test
    fun androidVersionWithApiLevel() {
        Assert.assertEquals("16 (API 37)", formatAndroidVersion("16", 37))
    }
}
