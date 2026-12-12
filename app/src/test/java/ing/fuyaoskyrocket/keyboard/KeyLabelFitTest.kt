// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.fitLabelBaseline
import ing.fuyaoskyrocket.keyboard.input.fitLabelScale
import ing.fuyaoskyrocket.keyboard.input.keyboard.hintLayout
import ing.fuyaoskyrocket.keyboard.input.keyboard.fitKeyMargin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyLabelFitTest {
    @Test fun extremeClassicMarginsLeaveTheLabelAVisibleFace() {
        assertEquals(7, fitKeyMargin(7, 42, 16))
        assertEquals(8, fitKeyMargin(24, 32, 16))
        assertEquals(0, fitKeyMargin(24, 12, 16))
        assertEquals(0, fitKeyMargin(-1, 42, 16))
    }

    @Test fun shortKeyConstrainsHeightEvenWhenTheLetterFitsHorizontally() {
        val scale = fitLabelScale(92, 39, 42f, 60f)
        assertEquals(.65f, scale, .00001f)
        val baseline = fitLabelBaseline(57f, 6, 39, -46, 14, scale)
        assertTrue(baseline - 46 * scale >= 5.999f)
        assertTrue(baseline + 14 * scale <= 45.001f)
    }

    @Test fun longSchemaLabelRespectsBothAxesAndNeverUpscales() {
        assertEquals(.5f, fitLabelScale(144, 80, 288f, 32f), .00001f)
        assertEquals(1f, fitLabelScale(144, 80, 86f, 49f), .00001f)
        assertEquals(0f, fitLabelScale(0, 80, 0f, 0f), 0f)
        assertEquals(0f, fitLabelScale(32, -1, 28f, 17f), 0f)
    }

    @Test fun stackedHintsSpendEdgePaddingBeforeShrinkingAndStillFitInLandscape() {
        fun hints(dp: Int) = hintLayout(96, dp * 3, 75f, 3f, 1f)
        val tall = hints(46)
        assertTrue(tall.stacked)
        assertEquals(6, tall.edge)
        assertEquals(27, tall.height)
        assertEquals(90, tall.width)
        assertEquals(3, tall.labelHorizontalInset)
        val normal = hints(42)
        assertTrue(normal.stacked)
        assertTrue(normal.edge < tall.edge)
        assertEquals(tall.height, normal.height)
        val landscape = hints(32)
        assertTrue(landscape.stacked)
        assertTrue(landscape.height in 18 until normal.height)
        assertTrue(hintLayout(96, 96, 120f, 3f, 1.6f).stacked)
        assertFalse(hints(23).stacked)
        assertFalse(hintLayout(96, 138, 75f, 3f, 1f, preferCorner = true).stacked)
    }

    @Test fun localizedCopyAndPasteUseTheWholeRowAndFitEvenOnShortKeys() {
        val wide = hintLayout(96, 126, 75f, 3f, 1f)
        assertEquals(1f, fitLabelScale(wide.width, wide.height, 54f, 26f), 0f)
        val narrow = hintLayout(72, 54, 75f, 3f, 1f)
        assertFalse(narrow.stacked)
        val scale = fitLabelScale(narrow.width, narrow.height, 134f, 28f)
        assertTrue(scale > 0f && 134f * scale <= narrow.width + .001f)
        assertTrue(28f * scale <= narrow.height)
    }

    @Test fun centeredMainAndCornerIconsStayClearOfBothHints() {
        for (height in 0..180) for (width in listOf(0, 43, 96, 144)) {
            for (scale in listOf(.6f, 1f, 1.6f)) {
                val hints = hintLayout(width, height, 80f * scale, 3f, scale, shortcut = true)
                val centerWidth = width - 2 * hints.labelHorizontalInset
                val centerHeight = height - 2 * hints.labelVerticalInset
                assertTrue(centerWidth >= 0 && centerHeight >= 0)
                assertTrue(2 * (hints.height + hints.edge) <= height)
                if (hints.stacked) {
                    assertTrue(hints.edge + hints.height <= hints.labelVerticalInset)
                    assertTrue(hints.width + 2 * (hints.shortcutSize + hints.side) <= width)
                } else {
                    assertTrue(hints.side + maxOf(hints.width, hints.shortcutSize) <= hints.labelHorizontalInset)
                }
                val fit = fitLabelScale(centerWidth, centerHeight, 70f, 80f)
                assertTrue(80f * fit <= centerHeight + .001f && 70f * fit <= centerWidth + .001f)
            }
        }
    }
}
