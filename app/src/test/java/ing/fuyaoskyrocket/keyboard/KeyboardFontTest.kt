// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.KeyboardWeight
import ing.fuyaoskyrocket.keyboard.input.isRobotoFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardFontTest {
    @Test fun systemRequestsUseLogicalWeightsBeforePlatformAdjustments() {
        assertEquals(400, KeyboardWeight.Regular.system)
        assertEquals(500, KeyboardWeight.Medium.system)
        assertEquals(550, KeyboardWeight.Title.system)
    }

    @Test fun skinTitleKeepsItsOwnBoldWeight() {
        assertEquals(700, KeyboardWeight.Title.skin)
        assertEquals(400, KeyboardWeight.Regular.skin)
        assertEquals(500, KeyboardWeight.Medium.skin)
    }

    @Test fun skinCanUsePlatformVariableOrStaticRoboto() {
        for (name in listOf("Roboto-Regular.ttf", "RobotoStatic-Medium.ttf", "Roboto[wdth,wght].ttf", "Roboto.ttf")) {
            assertTrue(name, isRobotoFace(name))
        }
    }

    @Test fun skinDoesNotMixOtherFamiliesIntoRoboto() {
        for (name in listOf("MiSansVF.ttf", "RobotoCondensed-Regular.ttf", "RobotoMono-Regular.ttf", "NotoColorEmoji.ttf")) {
            assertFalse(name, isRobotoFace(name))
        }
    }
}
