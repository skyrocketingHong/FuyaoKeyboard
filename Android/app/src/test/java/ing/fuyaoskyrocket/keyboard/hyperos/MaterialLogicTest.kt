/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.hyperos

import ing.fuyaoskyrocket.keyboard.input.glassPanelRadii
import ing.fuyaoskyrocket.keyboard.input.resolvePanelEffects
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MaterialLogicTest {
    @Test
    fun panelClipAndBlurShareTheSameTopArcsAndSquareBottom() {
        val panel = resolvePanelEffects(true, 46, 52, 3f, cornerDp = 26, widthDp = 390)
        assertEquals(78f, panel.cornerPx, 0f)
        for (height in listOf(720f, 900f)) {
            assertArrayEquals(floatArrayOf(78f, 78f, 78f, 78f, 0f, 0f, 0f, 0f),
                glassPanelRadii(1170f, height, panel.cornerPx), 0f)
        }
        assertArrayEquals(FloatArray(8), glassPanelRadii(1170f, 720f, 0f), 0f)
        assertArrayEquals(floatArrayOf(30f, 30f, 30f, 30f, 0f, 0f, 0f, 0f),
            glassPanelRadii(60f, 180f, panel.cornerPx), 0f)
    }

    @Test
    fun glassClearanceFitsNarrowWindowsAndOpaqueCornersKeepTheirOriginalShape() {
        for (width in 132..420) {
            val panel = resolvePanelEffects(true, 46, 52, 1f, cornerDp = 96, widthDp = width)
            assertTrue(width - 2 * panel.toolbarInsetPx >= 3 * 44)
        }
        val glass = resolvePanelEffects(true, 46, 52, 1f, cornerDp = 96, widthDp = 360)
        val opaque = resolvePanelEffects(false, 46, 52, 1f, cornerDp = 96, widthDp = 360)
        assertEquals(58, glass.toolbarInsetPx)
        assertEquals(26, opaque.toolbarInsetPx)
    }

    @Test
    fun switchingOffBypassesBothEffectsWithoutErasingCustomValues() {
        val panel = resolvePanelEffects(false, 16, 110, 3f)
        assertFalse(panel.transparent)
        assertEquals(1f, panel.opacity, 0f)
        assertEquals(0, panel.radiusPx)
    }

    @Test
    fun transparentKeyboardAlwaysRequestsBlurEvenForLegacyZeroRadius() {
        val panel = resolvePanelEffects(true, 100, 0, 3f)
        assertTrue(panel.transparent)
        assertEquals(0.99f, panel.opacity, 0f)
        assertEquals(3, panel.radiusPx)
    }

    @Test
    fun zeroTintDoesNotDisableBlurOrTheGlassRim() {
        val panel = resolvePanelEffects(true, 0, 32, 3f)
        assertTrue(panel.transparent)
        assertEquals(0f, panel.opacity, 0f)
        assertEquals(96, panel.radiusPx)
    }

    @Test
    fun radiusAndTintStayWithinTheSupportedRange() {
        assertEquals(61, resolvePanelEffects(true, 50, 20, 3.05f).radiusPx)
        assertEquals(480, resolvePanelEffects(true, 50, 160, 3f).radiusPx)
        assertEquals(640, resolvePanelEffects(true, 50, 220, 4f).radiusPx)
        assertEquals(0f, resolvePanelEffects(true, -1, 8, 3f).opacity, 0f)
    }
}
