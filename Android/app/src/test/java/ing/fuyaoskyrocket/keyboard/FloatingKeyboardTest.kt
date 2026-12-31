// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.FloatingAxis
import ing.fuyaoskyrocket.keyboard.input.glassPanelRadii
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardLayouts
import ing.fuyaoskyrocket.keyboard.input.keyboard.LandscapeLayout
import ing.fuyaoskyrocket.keyboard.input.resolvePanelEffects
import org.junit.Assert.*
import org.junit.Test

class FloatingKeyboardTest {
    @Test fun movesInsideActualWindowAndOnlyConsumesInsetsOnce() {
        val full = FloatingAxis(800, 0, 800, 36, 24, 8)
        val inset = FloatingAxis(740, 36, 800, 36, 24, 8)
        assertEquals(724, full.available)
        assertEquals(full.available, inset.available)
        assertEquals(44, full.position(360, 0f))
        assertEquals(408, full.position(360, 1f))
        for (step in 0..10) {
            val position = full.position(360, step / 10f)
            assertEquals(position, inset.position(360, step / 10f) + 36)
            assertEquals(step / 10f, full.fraction(360, position.toFloat(), 0f), .002f)
        }
        val vendor = FloatingAxis(330, 0, 390, 20, 24, 8)
        assertEquals(322, vendor.position(240, 1f) + 240)
    }

    @Test fun compositionOnlyShiftsTheKeysAtTheUpperBoundary() {
        val axis = FloatingAxis(400, 0, 400, 20, 20, 8)
        assertEquals(axis.position(190, .7f), axis.position(190, .7f, above = 48))
        assertEquals(76, axis.position(190, 0f, above = 48))
        assertEquals(372, axis.position(330, .5f, above = 48) + 330)
    }

    @Test fun tinyWindowsAndOutOfBoundsDragsStayBounded() {
        val compact = FloatingAxis(210, 0, 210, 24, 26, 8)
        assertEquals(32, compact.position(400, .9f))
        assertEquals(.9f, compact.fraction(400, 800f, .9f), 0f)
        assertEquals(0f, compact.fraction(80, -500f, .8f), 0f)
        assertEquals(1f, compact.fraction(80, 500f, .8f), 0f)
        assertEquals(1, FloatingAxis(0, 0, 0, 0, 0, 8).available)
    }

    @Test fun compactKeypadAndAllFourCornersBelongOnlyToFloatingMode() {
        val floating = KeyboardLayouts.numberRows(true, LandscapeLayout.Floating)
        assertEquals(KeyboardLayouts.numbers(false), floating.map { it.left })
        val effects = resolvePanelEffects(true, 40, 30, 2f, 96, 360, floating = true)
        assertTrue(effects.floating)
        assertEquals(48f, effects.cornerPx, 0f)
        assertArrayEquals(FloatArray(8) { 48f }, glassPanelRadii(720f, 440f, effects.cornerPx, true), 0f)
        assertArrayEquals(FloatArray(8) { 20f }, glassPanelRadii(40f, 400f, effects.cornerPx, true), 0f)
    }
}
