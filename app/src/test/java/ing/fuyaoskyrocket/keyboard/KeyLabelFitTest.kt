// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.fitLabelBaseline
import ing.fuyaoskyrocket.keyboard.input.fitLabelScale
import ing.fuyaoskyrocket.keyboard.input.keyboard.hintLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyLabelFitTest {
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

    @Test fun richSymbolsMoveToCornersBeforeTheyCanCropTheMiddleLetter() {
        val short = hintLayout(162, 21, 3, 33, 80f)
        assertFalse(short.stacked)
        assertEquals(33, short.trailing)
        val tall = hintLayout(240, 21, 3, 33, 80f)
        assertTrue(tall.stacked)
        assertTrue(240 - 2 * tall.labelInset >= 86)
        for (height in 12..320) {
            val hints = hintLayout(height, 21, 3, 33, 80f)
            assertTrue(height >= 2 * (hints.size + hints.edge))
            val room = height - 2 * hints.labelInset
            val scale = fitLabelScale(96 - hints.trailing, room, 70f, 80f)
            assertTrue(80f * scale <= room + .001f)
        }
    }
}
