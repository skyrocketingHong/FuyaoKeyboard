// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.bar.ui.toolbarSpring
import ing.fuyaoskyrocket.keyboard.input.bar.ui.toolbarWave
import kotlin.math.PI

import ing.fuyaoskyrocket.keyboard.data.theme.*
import ing.fuyaoskyrocket.keyboard.input.keyboard.*
import kotlin.math.pow
import org.junit.Assert.*
import org.junit.Test

class GboardProTest {
    @Test fun toolbarShapeMorphsWithoutChangingButtonBounds() {
        assertEquals(1f, toolbarWave(0.0, 0f, 0f), .00001f)
        assertEquals(.92f, toolbarWave(PI / 12, 0f, 0f), .00001f)
        assertEquals(.96f, toolbarWave(PI / 12, 1f, 0f), .00001f)
        assertEquals(.78f, toolbarWave(0.0, 0f, 1f), .00001f)
        assertEquals(1f, toolbarWave(PI / 4, 0f, 1f), .00001f)
        val curve = (0..100).map { toolbarSpring(it / 100f) }
        assertEquals(0f, curve.first(), 0f)
        assertEquals(1f, curve.last(), 0f)
        assertTrue(curve.zipWithNext().all { (a, b) -> a <= b })
    }

    @Test fun extractedPalettesAreIsolatedAndHaveBothColorSchemes() {
        val pro = KeyboardPalette.entries.filter { it.proOnly }
        assertEquals(6, pro.size)
        assertEquals(0xfff7effa.toInt(), KeyboardPalette.BlushLilac.proColors(false)!!.panel)
        assertEquals(0xff181122.toInt(), KeyboardPalette.BlushLilac.proColors(true)!!.panel)
        assertEquals(0xff000000.toInt(), KeyboardPalette.Amoled.proColors(false)!!.panel)
        for (entry in pro) {
            assertTrue(KeyboardSkin.Material.supports(entry))
            assertFalse(KeyboardSkin.Apple.supports(entry))
            assertFalse(KeyboardSkin.Classic.supports(entry))
            if (entry != KeyboardPalette.Amoled) assertNotEquals(entry.proColors(true), entry.proColors(false))
        }
    }

    @Test fun geometryOnlyInsetsTheFaceInsideItsTouchSlot() {
        val liquid = proShape(GboardProStyle.LiquidGlass, ProKeyRole.Letter)
        assertEquals(ProShape(2f, 2.6f, 3.2f, .43f, 1.35f), liquid)
        assertEquals(.5f, proShape(GboardProStyle.LiquidGlass, ProKeyRole.Space).round, 0f)
        assertEquals(1.4f, proShape(GboardProStyle.Glassmorphism, ProKeyRole.Action).side, 0f)
        assertEquals(1.7f, proShape(GboardProStyle.Glassmorphism, ProKeyRole.Language).side, 0f)
        assertEquals(.49f, proShape(GboardProStyle.Nothing, ProKeyRole.Action).round, 0f)
        for (style in GboardProStyle.entries) for (role in ProKeyRole.entries) {
            val box = proShape(style, role)
            assertTrue(box.side * 2 < 28 && box.top + box.bottom < 24)
        }
    }

    @Test fun extractedForegroundPairsKeepContrast() {
        fun luminance(color: Int) = listOf(16, 8, 0).map { (color ushr it and 255) / 255.0 }
            .map { if (it < .04045) it / 12.92 else ((it + .055) / 1.055).pow(2.4) }
            .zip(listOf(.2126, .7152, .0722)).sumOf { (v, weight) -> v * weight }
        fun contrast(fg: Int, bg: Int): Double {
            val a = luminance(fg)
            val b = luminance(bg)
            return (maxOf(a, b) + .05) / (minOf(a, b) + .05)
        }
        for (dark in listOf(false, true)) for (palette in KeyboardPalette.entries) {
            val colors = palette.proColors(dark) ?: continue
            assertTrue(contrast(colors.ink, colors.panel) >= 4.5)
            assertTrue(contrast(colors.ink, colors.key) >= 4.5)
            assertTrue(contrast(colors.ink, colors.secondary) >= 4.5)
            assertTrue(contrast(colors.onContainer, colors.container) >= 4.5)
        }
    }
}
