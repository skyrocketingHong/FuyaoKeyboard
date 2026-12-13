// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import android.content.res.Configuration
import ing.fuyaoskyrocket.keyboard.input.KeyboardWeight
import ing.fuyaoskyrocket.keyboard.input.resolveKeyboardWeight
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboardFontTest {
    @Test fun explicitStandardAdjustmentIsAppliedOnceRegardlessOfVendorSignals() {
        assertEquals(700, resolveKeyboardWeight(300, 700, 700, 100))
        assertEquals(350, resolveKeyboardWeight(-50, 400, 500, 20))
        assertEquals(400, resolveKeyboardWeight(Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED, 400, null, null))
    }

    @Test fun measuredWeightWinsOverSliderApproximation() {
        assertEquals(527, resolveKeyboardWeight(0, 500, 527, 85))
        assertEquals(500, resolveKeyboardWeight(0, 500, 400, 85))
        assertEquals(480, resolveKeyboardWeight(Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED, 400, 400, 70))
    }

    @Test fun unavailableOrInvalidVendorFieldsLeaveTheStandardDefault() {
        for (scale in listOf(null, -1, 50, 101)) {
            assertEquals(400, resolveKeyboardWeight(0, 0, Int.MAX_VALUE, scale))
        }
        assertEquals(200, resolveKeyboardWeight(0, 400, null, 0))
        assertEquals(600, resolveKeyboardWeight(0, 400, null, 100))
    }

    @Test fun rolesFollowTheSameBaselineAndClampAtTypefaceLimits() {
        assertEquals(listOf(470, 570, 620), KeyboardWeight.entries.map { it.resolve(470) })
        assertEquals(1000, KeyboardWeight.Title.resolve(960))
        assertEquals(1000, resolveKeyboardWeight(999, 400, null, null))
        assertEquals(1, resolveKeyboardWeight(Int.MIN_VALUE, 400, null, null))
    }
}
