// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.bar.ui.splitToolbarSlots
import ing.fuyaoskyrocket.keyboard.input.keyboard.*
import ing.fuyaoskyrocket.keyboard.input.picker.PickerWindow
import org.junit.Assert.*
import org.junit.Test

class SplitLayoutTest {
    private val split = listOf(LandscapeLayout.Split, LandscapeLayout.SplitNumbers)
    private fun KeyboardRow.keys() = left + center + right
    private fun List<KeyDef>.digits() = filterIsInstance<NumPadKey>()
        .map { it.sym - 0xffb0 }.filter { it in 0..9 }

    private fun KeyDef.press() = behaviors.filterIsInstance<KeyDef.Behavior.Press>().single().action
    private fun KeyDef.hold() = behaviors.filterIsInstance<KeyDef.Behavior.LongPress>().single().action

    @Test fun floatingDeckUsesOneLargeSpaceAndKeepsSymbolsOnTheNumberKey() {
        val rows = KeyboardLayouts.letterRows(LangSwitchBehavior.ToggleActivate, true, LandscapeLayout.Floating)
        assertEquals(listOf(10, 9, 9, 3), rows.map { it.left.size })
        assertTrue(rows.all { it.center.isEmpty() && it.right.isEmpty() })
        assertTrue(rows[2].left.first() is CapsKey)
        assertTrue(rows[2].left.last() is BackspaceKey)
        val bottom = rows.last().left
        assertEquals(listOf(.25f, .50f, .25f), bottom.map { it.percentWidth })
        assertEquals(KeyAction.LayoutSwitchAction(NumberKeyboard.Name), bottom[0].press())
        assertEquals(KeyAction.PickerSwitchAction(PickerWindow.Key.Symbol), bottom[0].hold())
        assertTrue(bottom[1] is SpaceKey && bottom[2] is ReturnKey)
        assertEquals(KeyAction.SpaceLongPressAction, bottom[1].hold())
    }

    @Test fun preservesAlphabetAndSpaceGesturesForBothHands() {
        for (layout in split) for (show in listOf(true, false)) for (behavior in LangSwitchBehavior.entries) {
            val rows = KeyboardLayouts.letterRows(behavior, show, layout)
            fun List<KeyDef>.letters() = filterIsInstance<AlphabetKey>().joinToString("") { it.character }
            assertEquals(listOf("QWERT", "ASDFG", "ZXCV"), rows.take(3).map { it.left.letters() })
            assertEquals(listOf("YUIOP", "HJKL", "BNM"), rows.take(3).map { it.right.letters() })
            val keys = rows.flatMap { it.keys() }
            assertTrue(rows[0].right.last() is BackspaceKey)
            assertTrue(rows[1].right.last() is ReturnKey)
            assertTrue(rows[2].left.first() is CapsKey && rows[2].right.last() is CapsKey)
            assertEquals(listOf(",", "."), rows[2].right.filterIsInstance<SymbolKey>().map { it.symbol })
            val bottom = rows.last()
            assertEquals(KeyAction.PickerSwitchAction(PickerWindow.Key.Emoji), bottom.left[1].press())
            val expectedHold = if (show && behavior == LangSwitchBehavior.NextInputMethodApp)
                KeyAction.LangSwitchAction else KeyAction.ToggleAscii
            assertEquals(expectedHold, bottom.left[1].hold())
            assertEquals(KeyAction.VoiceInput, bottom.left[2].press())
            assertEquals(R.id.button_voice, bottom.left[2].appearance.viewId)
            assertEquals(KeyAction.HideKeyboard, bottom.right.last().press())
            for (numbers in listOf(bottom.left.first(), bottom.right[1])) {
                assertEquals(KeyAction.LayoutSwitchAction(NumberKeyboard.Name), numbers.press())
                assertEquals(KeyAction.PickerSwitchAction(PickerWindow.Key.Symbol), numbers.hold())
            }
            assertEquals(1, keys.count { it is ReturnKey })
            assertEquals(1, keys.count { it is BackspaceKey })
            assertEquals(2, keys.count { it is CapsKey })
            for (shift in keys.filterIsInstance<CapsKey>()) {
                assertEquals(KeyAction.CapsAction(false), shift.press())
                assertEquals(KeyAction.CapsAction(true), shift.hold())
                assertEquals(KeyAction.CapsAction(true), shift.behaviors.filterIsInstance<KeyDef.Behavior.DoubleTap>().single().action)
            }
            for (hand in listOf(rows.last().left, rows.last().right)) {
                val space = hand.filterIsInstance<SpaceKey>().single()
                assertTrue(space.behaviors.any { it is KeyDef.Behavior.LongPress && it.action == KeyAction.SpaceLongPressAction })
            }
            if (layout == LandscapeLayout.Split) assertTrue(rows.all { it.center.isEmpty() })
            else {
                assertEquals(listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9), listOf(0)),
                    rows.map { it.center.digits() })
                for (key in rows.flatMap { it.center }) {
                    val press = key.behaviors.filterIsInstance<KeyDef.Behavior.Press>().single()
                    assertEquals(NumLockState, (press.action as KeyAction.SymAction).states)
                }
            }
        }
    }

    @Test fun numberPanelMovesDigitsWithoutLosingOrDuplicatingControls() {
        val original = KeyboardLayouts.numbers(true).flatten()
        for (layout in split) {
            val rows = KeyboardLayouts.numberRows(true, layout)
            val keys = rows.flatMap { it.keys() }
            assertEquals(original.digits(), keys.digits())
            assertEquals(original.size, keys.size)
            assertTrue(original.filter { listOf(it).digits().isEmpty() }.all { it in keys })
            if (layout == LandscapeLayout.Split) assertTrue(rows.all { it.center.isEmpty() })
            else assertTrue(rows.all { (it.left + it.right).digits().isEmpty() })
            assertEquals(KeyboardLayouts.numbers(false), KeyboardLayouts.numberRows(false, layout).map { it.left })
        }
    }

    @Test fun sixColumnsStaggerTheHomeRowAndKeepBothThumbsWithinReach() {
        for (layout in split) {
            val rows = KeyboardLayouts.letterRows(LangSwitchBehavior.ToggleActivate, true, layout)
            val bands = splitKeyboardBands(1024, 1f, layout == LandscapeLayout.SplitNumbers)
            assertEquals(266, bands.hand)
            val top = rows[0].splitSpans(1024, 1f)
            val home = rows[1].splitSpans(1024, 1f)
            assertEquals(0, top.first().start)
            assertEquals(22, home.first().start)
            assertEquals(22, home[home.size - rows[1].right.size].start - (1024 - bands.hand))
            assertEquals(222, top[rows[0].left.lastIndex].end)
            assertTrue(top.take(5).all { it.width in 44..45 })
            assertTrue(home.take(5).all { it.width in 44..45 })
            assertTrue(home.last().width in 66..67)
        }
        assertEquals(SplitBands(300, 0), splitKeyboardBands(1600, 1f, false))
        assertTrue(splitKeyboardBands(440, 1f, true).center >= 3 * 28)
    }

    @Test fun bothHandsKeepEveryToolbarButtonOutOfTheGap() {
        for (hand in 110..300 step 11) for (count in 0..21) {
            val widths = splitToolbarSlots(hand, count, 44)
            if (count < 2 || ((count + 1) / 2 + 1) * 44 > hand) {
                assertNull(widths)
            } else {
                val slots = checkNotNull(widths)
                assertEquals(count + 2, slots.size)
                assertTrue(slots.all { it >= 44 })
                assertEquals(hand, slots.take((count + 1) / 2 + 1).sum())
                assertEquals(hand, slots.takeLast(count / 2 + 1).sum())
            }
        }
    }

    @Test fun gapsStayClearAndTheCenterPadIsAlignedAtEveryWidth() {
        for (layout in split) {
            val rows = KeyboardLayouts.letterRows(LangSwitchBehavior.ToggleActivate, true, layout) +
                KeyboardLayouts.numberRows(true, layout)
            for (width in listOf(320, 441, 693, 854, 1280, 2561)) for (density in listOf(1f, 2.625f, 3f)) {
                for (row in rows) {
                    val spans = row.splitSpans(width, density)
                    assertEquals(row.keys().size, spans.size)
                    val bands = splitKeyboardBands(width, density, layout == LandscapeLayout.SplitNumbers)
                    assertTrue(spans.first().start >= 0)
                    assertEquals(width, spans.last().end)
                    assertTrue(spans.all { it.width > 0 })
                    assertTrue(spans.zipWithNext().all { (a, b) -> a.end <= b.start })
                    val left = spans[row.left.lastIndex].end
                    val right = spans[spans.size - row.right.size].start
                    assertTrue(left <= bands.hand && right >= width - bands.hand)
                    assertTrue(left < right)
                    val pad = spans.subList(row.left.size, spans.size - row.right.size)
                    if (pad.isNotEmpty()) {
                        assertEquals(bands.center, pad.last().end - pad.first().start)
                        assertTrue(pad.first().start > left && pad.last().end < right)
                        assertTrue(kotlin.math.abs(pad.first().start + pad.last().end - width) <= 1)
                        assertTrue(pad.maxOf { it.width } - pad.minOf { it.width } <= 1)
                    }
                }
            }
        }
        assertEquals(0, maxKeyboardSidePaddingDp(400, split = true))
        assertEquals(120, maxKeyboardSidePaddingDp(680, split = true))
    }
}
