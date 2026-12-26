// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.ui.compose.reorderTarget
import org.junit.Assert.assertEquals
import org.junit.Test

class ReorderRowsTest {
    @Test fun dragBothWaysAcrossWrappedLabels() {
        val sizes = intArrayOf(48, 72, 52, 44)
        assertEquals(0, reorderTarget(sizes, 0, 35f))
        assertEquals(1, reorderTarget(sizes, 0, 36f))
        assertEquals(2, reorderTarget(sizes, 0, 100f))
        assertEquals(0, reorderTarget(sizes, 3, -200f))
        assertEquals(3, reorderTarget(sizes, 1, 500f))
    }
}
