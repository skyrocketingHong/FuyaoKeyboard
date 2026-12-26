// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.bar.ui.toolbarSlots
import ing.fuyaoskyrocket.keyboard.input.bar.ui.toolbarInkCenter
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolbarIconCenter
import ing.fuyaoskyrocket.keyboard.input.bar.ui.middleGutter
import ing.fuyaoskyrocket.keyboard.input.bar.ui.barSideInset
import ing.fuyaoskyrocket.keyboard.input.fitLabelScale
import ing.fuyaoskyrocket.keyboard.input.keyboard.*
import org.junit.Assert.*
import org.junit.Test

class KeyControlsTest {
    @Test fun toolbarCentersUseVisiblePixelsAndIgnoreFaintFringes() {
        val pixels = IntArray(8 * 8)
        assertEquals(ToolbarIconCenter(.5f, .5f), toolbarInkCenter(pixels, 8))
        pixels[0] = 0x08ffffff
        pixels[1 * 8 + 2] = -1
        pixels[4 * 8 + 7] = -1
        assertEquals(ToolbarIconCenter(5f / 8, 3f / 8), toolbarInkCenter(pixels, 8))
        pixels[7 * 8] = -1
        assertEquals(ToolbarIconCenter(.5f, 4.5f / 8), toolbarInkCenter(pixels, 8))
    }

    @Test fun toolbarCentersRemainEvenWithFixedEdges() {
        for (count in 1..9) for (width in 90..720) {
            val gutter = middleGutter(width, count, 44)
            val slots = toolbarSlots(width - 2 * gutter, count, 44)
            if (width < 44 * (count + 2)) {
                assertEquals(0, gutter)
                continue
            }
            var x = 44 + gutter
            for (i in 1..count) {
                assertEquals(22f + i * (width - 44f) / (count + 1), x + slots[i] / 2f, 1f)
                x += slots[i]
            }
            assertEquals(width, x + gutter + 44)
        }
    }

    @Test fun numberPadKeepsExplicitBasesThroughOrdinaryZoom() {
        for ((rows, digit, operator) in listOf(Triple(KeyboardLayouts.numbers(false), 24f, 20f),
            Triple(KeyboardLayouts.numbers(true), 20f, 18f))) {
            rows.flatten().filter { it is NumPadKey || it is SymbolKey }.forEach {
                val face = it.appearance as KeyDef.Appearance.Text
                assertTrue(face.explicitBaseSize)
                assertEquals(if (face.displayText.single().isDigit()) digit else operator, face.textSize, 0f)
                for (scale in listOf(.6f, 1f, 1.2f, 1.4f)) {
                    val size = face.textSize * scale
                    assertEquals(1f, fitLabelScale(44, 40, size * .7f, size), 0f)
                }
            }
        }
        assertTrue(hintLayout(100, 180, 63f, 3f, .7f).height < hintLayout(100, 180, 63f, 3f, 1.5f).height)
    }

    @Test fun barInsetsPreserveTheirMinimumContentWidth() {
        for (width in 0..720) for (reserved in listOf(104, 132, 192)) {
            val side = barSideInset(width, 72, reserved)
            assertTrue(side in 0..72)
            assertTrue(width - 2 * side >= minOf(width, reserved))
        }
        assertEquals(16, barSideInset(360, 16, 132))
    }

    @Test fun toolbarPinsBothEndsAndSharesOnlyTheRemainingWidth() {
        for (count in 0..9) for (width in 90..720) {
            val slots = toolbarSlots(width, count, 44)
            assertEquals(count + 2, slots.size)
            assertEquals(44, slots.first())
            assertEquals(44, slots.last())
            if (count == 0) continue
            val middle = slots.sliceArray(1..count)
            assertEquals(maxOf(width - 88, count * 44), middle.sum())
            assertTrue(middle.min() >= 44 && middle.max() - middle.min() <= 1)
        }
        // Zero configured actions still leaves the center available for clipboard suggestions.
        assertArrayEquals(intArrayOf(44, 44), toolbarSlots(360, 0, 44))
        assertArrayEquals(intArrayOf(44, 272, 44), toolbarSlots(360, 1, 44))
        assertArrayEquals(intArrayOf(44, 68, 68, 68, 68, 44), toolbarSlots(360, 4, 44))
        assertArrayEquals(intArrayOf(44, 91, 90, 91, 44), toolbarSlots(360, 3, 44))
    }

    @Test fun languageKeyMatchesItsActionAndReturnsWidthToSpace() {
        for (action in LangSwitchBehavior.entries) {
            val row = KeyboardLayouts.letters(action, true).last()
            val hidden = KeyboardLayouts.letters(action, false).last()
            assertTrue(hidden.none { it is LanguageKey })
            assertEquals(.45f, hidden.single { it is SpaceKey }.percentWidth, .0001f)
            assertEquals(row.filterNot { it is LanguageKey || it is SpaceKey }.map { it.percentWidth },
                hidden.filterNot { it is SpaceKey }.map { it.percentWidth })
            val key = row[row.lastIndex - 1]
            assertTrue(row[row.lastIndex - 2] is SpaceKey && key is LanguageKey)
            assertEquals(action == LangSwitchBehavior.ToggleActivate, key.appearance is KeyDef.Appearance.Text)
            val press = key.behaviors.filterIsInstance<KeyDef.Behavior.Press>().single()
            assertEquals(if (action == LangSwitchBehavior.ToggleActivate) KeyAction.ToggleAscii else KeyAction.LangSwitchAction, press.action)
            assertTrue(key.behaviors.any { it is KeyDef.Behavior.LongPress && it.action == KeyAction.ShowInputMethodPickerAction })
        }
    }

    @Test fun touchWidthsAndEdgeExpansionAreIndependentOfDrawing() {
        val layout = KeyboardLayouts.letters(LangSwitchBehavior.ToggleActivate, true)
        val rows = layout + KeyboardLayouts.numbers(false) + KeyboardLayouts.numbers(true)
        for (row in rows) {
            val plain = touchSlots(row, false)
            val expanded = touchSlots(row, true)
            assertEquals(row.map { it.percentWidth }, plain.map { it.width })
            for ((slot, key) in expanded.zip(row)) {
                assertEquals(key.percentWidth, slot.width * (1 - slot.insetLeft - slot.insetRight), .0001f)
            }
            if (expanded.none { it.width == 0f })
                assertEquals(1f, expanded.sumOf { it.width.toDouble() }.toFloat(), .0001f)
        }
        assertEquals(.15f, touchSlots(layout[1], true).first().width, .0001f)
        assertEquals(.1f, touchSlots(layout[1], false).first().width, .0001f)
    }
}
