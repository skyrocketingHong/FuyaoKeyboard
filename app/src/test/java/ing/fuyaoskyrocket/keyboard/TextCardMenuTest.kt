// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import androidx.compose.ui.unit.IntRect
import ing.fuyaoskyrocket.keyboard.input.clipboard.menuPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextCardMenuTest {
    @Test fun positionsBesideEitherColumnAndClearsHeaderAndBottom() {
        val left = menuPosition(IntRect(10, 40, 196, 96), 400, 250, 40, 6, 184, 168)
        assertEquals(202, left.x)
        assertEquals(46, left.y)
        val right = menuPosition(IntRect(204, 200, 390, 250), 400, 250, 40, 6, 184, 168)
        assertEquals(14, right.x)
        assertEquals(244, right.y + 168)
    }

    @Test fun singleColumnUsesAvailableSpaceAboveOrBelow() {
        for (top in listOf(44, 234)) {
            val card = IntRect(10, top, 250, top + 52)
            val point = menuPosition(card, 260, 300, 40, 6, 184, 116)
            assertTrue(point.x in 6..70 && point.y in 46..178)
            assertTrue(point.y + 116 < card.top || point.y > card.bottom)
        }
    }
}
