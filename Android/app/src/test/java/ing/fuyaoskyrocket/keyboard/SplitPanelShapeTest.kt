// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.PanelRegion
import ing.fuyaoskyrocket.keyboard.input.SplitPanelShape
import ing.fuyaoskyrocket.keyboard.input.keyboard.splitKeyboardBands
import ing.fuyaoskyrocket.keyboard.input.panelRegions
import org.junit.Assert.*
import org.junit.Test

class SplitPanelShapeTest {
    @Test fun handsFollowKeyBandsAndLeaveHeaderAndEmptyCenterClear() {
        for (width in listOf(440, 831, 1332, 2561)) for (density in listOf(1f, 2.625f)) {
            val shape = SplitPanelShape(sidePx = 23, keysTop = 52, keysBottom = 264, numbers = false)
            val bands = splitKeyboardBands(width - 46, density, false)
            val hands = panelRegions(width, 264, density, 0f, false, shape)
            assertEquals(2, hands.size)
            assertTrue(hands.all { it.top == 0 && it.bottom == 264 && it.radius > 0f && it.allCorners && it.rim })
            assertEquals(0, hands.first().left)
            assertEquals(23 + bands.hand, hands.first().right)
            assertEquals(width - 23 - bands.hand, hands.last().left)
            assertEquals(width, hands.last().right)
            assertTrue(hands.first().right < hands.last().left)
        }
    }

    @Test fun numberPadOnlyCoversKeysAndOnlyDockGrowsIntoVendorSpace() {
        val shape = SplitPanelShape(sidePx = 19, keysTop = 73, keysBottom = 301, numbers = true)
        val bands = splitKeyboardBands(931 - 38, 1.5f, true)
        val local = panelRegions(931, 357, 1.5f, 96f, false, shape)
        val extended = panelRegions(931, 401, 1.5f, 96f, false, shape)
        assertEquals(4, local.size)
        assertEquals(local.take(3), extended.take(3))
        val (left, right, center, dock) = extended
        assertTrue(left.right < center.left && center.right < right.left)
        assertEquals((931 - bands.center) / 2, center.left)
        assertEquals(bands.center, center.right - center.left)
        assertEquals(73, center.top)
        assertEquals(301, center.bottom)
        assertTrue(center.allCorners && center.rim)
        assertEquals(PanelRegion(0, 301, 931, 401, 0f, false, rim = false), dock)
    }

    @Test fun changingModeOrWindowSizeCannotRetainAnOldBlurRegion() {
        val shape = SplitPanelShape(0, 52, 264, true)
        assertTrue(panelRegions(0, 96, 1f, 14f, false, shape).isEmpty())
        val clipped = panelRegions(760, 48, 1f, 14f, false, shape)
        assertEquals(2, clipped.size)
        assertTrue(clipped.all { it.bottom == 48 && it.radius <= 24f })
        for (floating in listOf(false, true)) {
            assertEquals(PanelRegion(0, 0, 760, 310, 24f, floating),
                panelRegions(760, 310, 1f, 24f, floating, null).single())
        }
    }
}
