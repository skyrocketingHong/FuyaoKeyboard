// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.bar.ui.splitToolbarSlots
import ing.fuyaoskyrocket.keyboard.input.keyboard.*
import ing.fuyaoskyrocket.keyboard.input.picker.PickerWindow
import org.junit.Assert.*
import org.junit.Test

class SplitLayoutTest {
    private val split = LandscapeLayout.entries.filter { it.split }
    private fun KeyboardRow.keys() = left + center + right
    private fun List<KeyDef>.digits() = filterIsInstance<NumPadKey>()
        .map { it.sym - 0xffb0 }.filter { it in 0..9 }

    private fun KeyDef.press() = behaviors.filterIsInstance<KeyDef.Behavior.Press>().single().action
    private fun KeyDef.hold() = behaviors.filterIsInstance<KeyDef.Behavior.LongPress>().single().action

    private fun checkControls(bottom: List<KeyDef>, show: Boolean, behavior: LangSwitchBehavior) {
        assertEquals(if (show) 7 else 6, bottom.size)
        assertEquals(KeyAction.LayoutSwitchAction(NumberKeyboard.Name), bottom[0].press())
        assertEquals(KeyAction.PickerSwitchAction(PickerWindow.Key.Symbol), bottom[1].press())
        assertEquals(KeyAction.PickerSwitchAction(PickerWindow.Key.Emoji), bottom[2].press())
        assertEquals(KeyAction.ToggleAscii, bottom[2].hold())
        assertEquals(",", (bottom[3] as SymbolKey).symbol)
        assertTrue(bottom[4] is SpaceKey)
        assertEquals(KeyAction.SpaceLongPressAction, bottom[4].hold())
        if (show) {
            val language = bottom[5] as LanguageKey
            val action = if (behavior == LangSwitchBehavior.ToggleActivate)
                KeyAction.ToggleAscii else KeyAction.LangSwitchAction
            assertEquals(action, language.press())
            assertEquals(KeyAction.ShowInputMethodPickerAction, language.hold())
        }
        assertTrue(bottom.last() is ReturnKey)
    }

    @Test fun joinedLayoutSplitsOnlyTheKeyRows() {
        assertTrue(LandscapeLayout.SplitJoined in split)
        assertFalse(LandscapeLayout.SplitJoined.separatePanels)
        assertTrue(LandscapeLayout.Split.separatePanels)
        assertTrue(LandscapeLayout.SplitNumbers.separatePanels)
    }

    @Test fun floatingDeckKeepsTheStandardRowsAndControls() {
        for (show in listOf(true, false)) for (behavior in LangSwitchBehavior.entries) {
            val rows = KeyboardLayouts.letterRows(behavior, show, LandscapeLayout.Floating)
            val standard = KeyboardLayouts.letters(behavior, show)
            assertTrue(rows.all { it.center.isEmpty() && it.right.isEmpty() })
            assertEquals(standard.take(3), rows.take(3).map { it.left })
            val bottom = rows.last().left
            assertEquals(standard.last().map { it.percentWidth }, bottom.map { it.percentWidth })
            checkControls(bottom, show, behavior)
        }
    }

    @Test fun preservesAlphabetAndSpaceGesturesForBothHands() {
        for (layout in split) for (show in listOf(true, false)) for (behavior in LangSwitchBehavior.entries) {
            val rows = KeyboardLayouts.letterRows(behavior, show, layout)
            fun List<KeyDef>.letters() = filterIsInstance<AlphabetKey>().joinToString("") { it.character }
            assertEquals(listOf("QWERT", "ASDFG", "ZXCV"), rows.take(3).map { it.left.letters() })
            assertEquals(listOf("YUIOP", "HJKL", "BNM"), rows.take(3).map { it.right.letters() })
            assertEquals(KeyboardLayouts.letters(behavior, show).take(3), rows.take(3).map { it.left + it.right })
            val keys = rows.flatMap { it.keys() }
            assertTrue(rows[2].left.first() is CapsKey && rows[2].right.last() is BackspaceKey)
            val bottom = rows.last()
            assertTrue(bottom.left.last() is SpaceKey)
            assertEquals(KeyAction.SpaceLongPressAction, bottom.left.last().hold())
            checkControls(bottom.left.dropLast(1) + bottom.right, show, behavior)
            assertEquals(1, keys.count { it is ReturnKey })
            assertEquals(1, keys.count { it is BackspaceKey })
            val shift = keys.filterIsInstance<CapsKey>().single()
            assertEquals(KeyAction.CapsAction(false), shift.press())
            assertEquals(KeyAction.CapsAction(true), shift.hold())
            assertEquals(KeyAction.CapsAction(true), shift.behaviors.filterIsInstance<KeyDef.Behavior.DoubleTap>().single().action)
            if (layout != LandscapeLayout.SplitNumbers) assertTrue(rows.all { it.center.isEmpty() })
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
            if (layout != LandscapeLayout.SplitNumbers) assertTrue(rows.all { it.center.isEmpty() })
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
            assertEquals(22, 1024 - home.last().end)
            assertEquals(222, top[rows[0].left.lastIndex].end)
            assertTrue(top.take(5).all { it.width in 44..45 })
            assertTrue(home.take(5).all { it.width in 44..45 })
            assertTrue(home.takeLast(4).all { it.width in 44..45 })
            val lower = rows[2].splitSpans(1024, 1f)
            assertTrue(lower.first().width in 66..67 && lower.last().width in 66..67)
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
                val letters = rows.take(3).flatMap { row ->
                    row.keys().zip(row.splitSpans(width, density))
                        .filter { it.first is AlphabetKey }.map { it.second.width }
                }
                assertTrue(letters.max() - letters.min() <= 1)
                for (row in rows) {
                    val spans = row.splitSpans(width, density)
                    assertEquals(row.keys().size, spans.size)
                    val bands = splitKeyboardBands(width, density, layout == LandscapeLayout.SplitNumbers)
                    assertTrue(spans.first().start >= 0)
                    assertEquals(spans.first().start, width - spans.last().end)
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
