// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.data.theme.InitialPanel
import ing.fuyaoskyrocket.keyboard.data.theme.initialPanelSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class PanelPreferencesTest {
    @Test fun upgradesOnlyTheVisibleLegacyThemeEffects() {
        val saved = mapOf("classic_rounded_panel" to true, "hyper_panel_radius" to 25,
            "hyper_panel_opacity" to 88, "hyper_blur_radius" to 45)
        assertEquals(InitialPanel(false, 68, 16), initialPanelSettings(saved + ("keyboard_skin" to "Classic")))
        assertEquals(InitialPanel(false, 68, 0), initialPanelSettings(saved + ("keyboard_skin" to "Material")))
        assertEquals(InitialPanel(true, 88, 25), initialPanelSettings(saved + ("keyboard_skin" to "Hyper")))
    }

    @Test fun keepsTranslucencyAndBoundsInvalidLegacyValues() {
        val saved = mapOf("blur_keyboard" to false, "panel_radius" to 300, "panel_opacity" to -1)
        assertEquals(InitialPanel(true, 0, 96), initialPanelSettings(saved))
        assertEquals(InitialPanel(true, 78, 16), initialPanelSettings(mapOf("keyboard_skin" to "Hyper")))
        assertEquals(InitialPanel(false, 68, 0), initialPanelSettings(emptyMap<String, Any>()))
    }
}
