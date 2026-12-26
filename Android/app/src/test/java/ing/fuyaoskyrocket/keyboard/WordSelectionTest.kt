// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.clipboard.dragRange
import ing.fuyaoskyrocket.keyboard.input.clipboard.startsWordDrag
import java.util.BitSet
import org.junit.Assert.*
import org.junit.Test

class WordSelectionTest {
    private fun bits(vararg ids: Int) = BitSet().apply { ids.forEach { set(it) } }

    @Test fun extendingAndReversingPreserveEarlierChoices() {
        val base = bits(1, 5, 7)
        assertEquals(bits(1, 3, 4, 5, 6, 7), dragRange(base, 3, 6))
        assertEquals(bits(1, 3, 4, 5, 7), dragRange(base, 3, 4))
        assertEquals(bits(0, 1, 2, 3, 5, 7), dragRange(base, 3, 0))
        assertEquals(bits(1, 5, 7), base)
    }

    @Test fun startingOnSelectedWordClearsInsteadOfToggling() {
        val base = bits(1, 4, 6, 8)
        assertEquals(bits(1, 8), dragRange(base, 6, 3))
        assertEquals(bits(1, 4, 8), dragRange(base, 6, 6))
    }

    @Test fun ordinaryVerticalSwipesStillScroll() {
        assertFalse(startsWordDrag(4f, -20f, false))
        assertTrue(startsWordDrag(-20f, 4f, false))
        assertTrue(startsWordDrag(0f, 20f, true))
    }
}
