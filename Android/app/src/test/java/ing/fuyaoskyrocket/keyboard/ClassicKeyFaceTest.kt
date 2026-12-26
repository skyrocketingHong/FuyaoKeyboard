// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.keyboard.ClassicFace
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef.Appearance.Border
import ing.fuyaoskyrocket.keyboard.input.keyboard.classicFace
import ing.fuyaoskyrocket.keyboard.input.keyboard.classicHintLayout
import org.junit.Assert.*
import org.junit.Test

class ClassicKeyFaceTest {
    @Test fun originalBorderlessLayoutOnlyPaintsSpaceAndReturn() {
        assertEquals(ClassicFace.Flat, classicFace(-1, Border.Default, false, false, true))
        assertEquals(ClassicFace.Space, classicFace(R.id.button_space, Border.Special, false, false, true))
        assertEquals(ClassicFace.Return, classicFace(R.id.button_return, Border.Special, false, false, true))
        assertEquals(ClassicFace.Flat, classicFace(-1, Border.Off, true, true, true))
    }

    @Test fun strokeReplacesShadowEvenWhenShadowPreferenceRemainsEnabled() {
        assertEquals(ClassicFace.Outlined, classicFace(-1, Border.Default, true, true, true))
        assertEquals(ClassicFace.Raised, classicFace(-1, Border.On, false, false, true))
        assertEquals(ClassicFace.Filled, classicFace(-1, Border.Default, true, false, false))
    }

    @Test fun bottomAndCornerHintsScaleInTheirOwnSpace() {
        val portrait = classicHintLayout(90, 120, 3f, 1f, false)
        assertEquals(32, portrait.height)
        assertEquals(6, portrait.edge)
        assertEquals(38, portrait.labelVerticalInset)
        val landscape = classicHintLayout(150, 72, 3f, 1f, true)
        assertEquals(12, landscape.side)
        assertEquals(0, landscape.labelVerticalInset)
        assertTrue(landscape.height <= 72 * 2 / 5)
    }
}
