package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.popup.bubbleHeadLeft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyPopupBubbleTest {
    @Test
    fun headStaysInThePopupWindowWhileTheBaseFollowsItsKey() {
        for (center in 36..364) {
            val left = bubbleHeadLeft(center, 50, 20, 380)
            val baseOffset = center - 16 - left
            assertTrue(left >= 20 && left + 50 <= 380)
            assertTrue(baseOffset in 0..18)
        }
        assertEquals(20, bubbleHeadLeft(36, 50, 20, 380))
        assertEquals(175, bubbleHeadLeft(200, 50, 20, 380))
        assertEquals(330, bubbleHeadLeft(364, 50, 20, 380))
    }
}
