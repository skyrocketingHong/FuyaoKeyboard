// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardLayouts
import ing.fuyaoskyrocket.keyboard.input.keyboard.LangSwitchBehavior

import ing.fuyaoskyrocket.keyboard.input.keyboard.paletteGlassColor

import ing.fuyaoskyrocket.keyboard.input.keyboard.appleCap
import kotlin.math.pow

import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardPalette
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.input.keyboard.EmojiKey
import ing.fuyaoskyrocket.keyboard.input.keyboard.FuyaoKeySwipe
import ing.fuyaoskyrocket.keyboard.input.keyboard.GlassRole
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef
import ing.fuyaoskyrocket.keyboard.input.keyboard.NumberKeyboard
import ing.fuyaoskyrocket.keyboard.input.keyboard.SpaceKey
import ing.fuyaoskyrocket.keyboard.input.keyboard.glassColor
import ing.fuyaoskyrocket.keyboard.input.keyboard.keyRowGeometry
import ing.fuyaoskyrocket.keyboard.input.keyboard.fitRowInsets
import ing.fuyaoskyrocket.keyboard.input.picker.PickerWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardSkinTest {
    @Test fun palettesAndPanelDefaultsStayIndependent() {
        assertEquals(KeyboardPalette.Original, KeyboardSkin.Classic.defaultPalette)
        assertEquals(KeyboardPalette.Dynamic, KeyboardSkin.Material.defaultPalette)
        assertEquals(KeyboardPalette.AppleGlass, KeyboardSkin.Apple.defaultPalette)
        for (skin in KeyboardSkin.entries) {
            assertTrue(skin.supports(skin.defaultPalette))
            assertEquals(skin == KeyboardSkin.Classic, skin.supports(KeyboardPalette.Original))
            assertEquals(skin == KeyboardSkin.Apple, skin.supports(KeyboardPalette.AppleGlass))
            val panel = skin.panelDefaults
            val apple = skin == KeyboardSkin.Apple
            assertEquals(apple, panel.transparent)
            assertEquals(if (apple) 54 else 42, 100 - panel.opacity)
            assertEquals(if (apple) 52 else 44, panel.blurDp)
            assertEquals(when (skin) { KeyboardSkin.Apple -> 26; KeyboardSkin.Material -> 28; else -> 0 }, panel.radiusDp)
        }
        // Dynamic is one choice for the two system color modes. Frost is a local addition.
        val gboard = KeyboardPalette.entries.filter(KeyboardSkin.Material::supports).filterNot { it.proOnly } - KeyboardPalette.Frost
        assertEquals(25, gboard.size + 1)
        assertTrue(KeyboardPalette.NoBackground in gboard)
    }

    @Test fun glassRolesKeepTheUnderlyingPanelVisible() {
        for (skin in KeyboardSkin.entries) {
            val apple = skin == KeyboardSkin.Apple
            fun color(dark: Boolean, role: GlassRole) = glassColor(skin, dark, role, 0xff005bc4.toInt())
            assertEquals(if (apple) 0x38ffffff else 0x30ffffff, color(true, GlassRole.Letter))
            assertEquals(if (apple) 0x26ffffff else 0x1cffffff, color(true, GlassRole.Function))
            assertEquals(if (apple) 0xff0a84ff.toInt() else 0xeb005bc4.toInt(), color(true, GlassRole.Action))
            assertEquals(if (apple) 0xf2ffffff.toInt() else 0xd4ffffff.toInt(), color(false, GlassRole.Letter))
            assertEquals(if (apple) 0xb8dde3ec.toInt() else 0xb0dce2ea.toInt(), color(false, GlassRole.Function))
            assertEquals(if (apple) 0xff007aff.toInt() else 0xeb005bc4.toInt(), color(false, GlassRole.Action))
        }
    }

    @Test fun applePaletteKeepsTheRequestedColorRolesAndTransparentKeys() {
        for (color in listOf(0xff7843cb.toInt(), 0xff19a173.toInt(), 0xffda3840.toInt())) {
            assertEquals(color, paletteGlassColor(color, GlassRole.Action))
            assertEquals(color and 0xffffff, paletteGlassColor(color, GlassRole.Letter) and 0xffffff)
            assertEquals(214, paletteGlassColor(color, GlassRole.Function) ushr 24)
        }
        assertEquals(0, paletteGlassColor(0, GlassRole.Letter))
    }

    @Test fun appleDepthUsesIndependentStopsAndAccent() {
        val skin = KeyboardSkin.Apple
        assertEquals(9.5f, skin.keyRadiusDp, 0f)
        assertEquals(0xffe8edf3.toInt(), skin.panelDefaults.lightBase)
        assertEquals(0xff181b20.toInt(), skin.panelDefaults.darkBase)
        assertEquals(0xe0ffffff.toInt(), appleCap(false, GlassRole.Letter).bottom)
        assertEquals(0xa3d3dbe6.toInt(), appleCap(false, GlassRole.Function).bottom)
        assertEquals(0x24ffffff, appleCap(true, GlassRole.Letter).bottom)
        assertEquals(0x1affffff, appleCap(true, GlassRole.Function).bottom)
        for (role in listOf(GlassRole.Letter, GlassRole.Function, GlassRole.Action)) {
            assertEquals(glassColor(skin, false, role, 0xff88ff88.toInt()),
                glassColor(skin, false, role, 0xffff0000.toInt()))
        }
    }

    @Test fun hintsCanMeetContrastAtBothEndsEvenWhenPressed() {
        fun luminance(rgb: List<Double>): Double = rgb.map {
            if (it <= .04045) it / 12.92 else ((it + .055) / 1.055).pow(2.4)
        }.zip(listOf(.2126, .7152, .0722)).sumOf { it.first * it.second }
        for (dark in listOf(false, true)) for (role in listOf(GlassRole.Letter, GlassRole.Function)) {
            val fill = appleCap(dark, role)
            val panel = if (dark) KeyboardSkin.Apple.panelDefaults.darkBase else 0
            for (stop in listOf(fill.top, fill.bottom)) for (pressed in listOf(true, false)) {
                val alpha = (stop ushr 24) / 255.0
                val background = listOf(16, 8, 0).map { shift ->
                    fun channel(argb: Int) = (argb ushr shift and 255) / 255.0
                    val base = channel(stop) * alpha + channel(panel) * (1 - alpha)
                    if (!pressed) base else if (dark) base * .91 + .09 else base * .93
                }
                val ratio = if (dark) 1.05 / (luminance(background) + .05) else (luminance(background) + .05) / .05
                assertTrue(ratio >= 4.5)
            }
        }
    }

    @Test fun visualInsetsPreserveOuterSpacingAndEqualFaceHeights() {
        for (skin in KeyboardSkin.entries) for (landscape in listOf(false, true)) {
            val rows = List(4) { keyRowGeometry(skin, it, 4, landscape, 3f, startsWithShift = it == 2) }
            val leading = when (skin) {
                KeyboardSkin.Classic -> 0
                KeyboardSkin.Apple -> if (landscape) 12 else 18
                KeyboardSkin.Material -> if (landscape) 6 else 24
            }
            assertEquals(leading, rows.first().top)
            assertEquals(if (skin == KeyboardSkin.Apple && !landscape) 6 else 0, rows.last().bottom)
            assertTrue(rows.all { it.top >= 0 && it.bottom >= 0 })
            val gap = when {
                skin == KeyboardSkin.Classic -> 0
                landscape -> 18
                skin == KeyboardSkin.Apple -> 33
                else -> 30
            }
            rows.zipWithNext().forEach { (a, b) -> assertEquals(gap, a.bottom + b.top) }
            val insets = rows.map { it.top + it.bottom }
            assertTrue(insets.max() - insets.min() <= 1)
            assertEquals(if (skin == KeyboardSkin.Apple) 18 else 0, rows[2].groupInset)
        }
    }

    @Test fun customSpacingLeavesVisibleFacesInShortRows() {
        for (skin in KeyboardSkin.entries) for (landscape in listOf(false, true)) {
            for (scale in listOf(0f, .5f, 1f, 2f)) for (index in 0..3) {
                val row = keyRowGeometry(skin, index, 4, landscape, 3f, vertical = scale)
                for (height in listOf(26, 48, 72, 128)) {
                    val (top, bottom) = fitRowInsets(row.top, row.bottom, height, 48)
                    assertTrue(height - top - bottom >= minOf(height, 48))
                }
            }
        }
    }

    @Test fun auxiliaryRowsDoNotInheritMainKeyboardInsets() {
        val rows = List(4) { keyRowGeometry(KeyboardSkin.Material, it, 4, false, 2.75f, main = false) }
        assertEquals(0, rows.first().top)
        assertEquals(0, rows.last().bottom)
        rows.zipWithNext().forEach { (a, b) -> assertEquals(28, a.bottom + b.top) }
    }

    @Test fun sharedBottomRowKeepsDirectActionsAndFlicks() {
        val rows = KeyboardLayouts.letters(LangSwitchBehavior.ToggleActivate, true)
        assertEquals(listOf(10, 9, 9, 7), rows.map { it.size })
        val keys = rows.last()
        assertEquals(listOf(.1f, .1f, .1f, .1f, .35f, .1f, .15f), keys.map { it.percentWidth })
        assertEquals(1f, keys.sumOf { it.percentWidth.toDouble() }.toFloat(), .0001f)
        fun press(index: Int) = keys[index].behaviors.filterIsInstance<KeyDef.Behavior.Press>().single().action
        assertEquals(KeyAction.LayoutSwitchAction(NumberKeyboard.Name), press(0))
        assertEquals(KeyAction.PickerSwitchAction(PickerWindow.Key.Symbol), press(1))
        assertTrue(keys[2] is EmojiKey)
        assertEquals(R.id.button_emoji, keys[2].appearance.viewId)
        assertEquals(KeyAction.PickerSwitchAction(PickerWindow.Key.Emoji), press(2))
        assertEquals(KeyAction.CharacterAction(","), press(3))
        assertEquals(KeyAction.CommitAction("。"), FuyaoKeySwipe.forKey(keys[3])?.up)
        assertEquals(KeyAction.CommitAction("?"), FuyaoKeySwipe.forKey(keys[3])?.down)
        assertTrue(keys[4] is SpaceKey)
        assertEquals(KeyAction.ToggleAscii, press(5))
        assertEquals(R.id.button_return, keys[6].appearance.viewId)
    }
}
