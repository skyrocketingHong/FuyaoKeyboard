// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.keyboard.*
import org.junit.Assert.*
import org.junit.Test

class SplitLayoutTest {
    private val split = listOf(LandscapeLayout.Split, LandscapeLayout.SplitNumbers)
    private fun KeyboardRow.keys() = left + center + right
    private fun List<KeyDef>.digits() = filterIsInstance<NumPadKey>()
        .map { it.sym - 0xffb0 }.filter { it in 0..9 }

    @Test fun preservesAlphabetAndSpaceGesturesForBothHands() {
        for (layout in split) for (show in listOf(true, false)) for (behavior in LangSwitchBehavior.entries) {
            val rows = KeyboardLayouts.letterRows(behavior, show, layout)
            fun List<KeyDef>.letters() = filterIsInstance<AlphabetKey>().joinToString("") { it.character }
            assertEquals(listOf("QWERT", "ASDFG", "ZXCV"), rows.take(3).map { it.left.letters() })
            assertEquals(listOf("YUIOP", "HJKL", "BNM"), rows.take(3).map { it.right.letters() })
            val keys = rows.flatMap { it.keys() }
            assertEquals(if (show) 1 else 0, keys.count { it is LanguageKey })
            assertEquals(1, keys.count { it is ReturnKey })
            assertEquals(1, keys.count { it is BackspaceKey })
            assertEquals(1, keys.count { it is CapsKey })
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

    @Test fun gapsStayClearAndTheCenterPadIsAlignedAtEveryWidth() {
        for (layout in split) {
            val rows = KeyboardLayouts.letterRows(LangSwitchBehavior.ToggleActivate, true, layout) +
                KeyboardLayouts.numberRows(true, layout)
            for (width in listOf(320, 441, 693, 854, 1280, 2561)) for (density in listOf(1f, 2.625f, 3f)) {
                for (row in rows) {
                    val spans = row.splitSpans(width, density)
                    assertEquals(row.keys().size, spans.size)
                    assertEquals(0, spans.first().start)
                    assertEquals(width, spans.last().end)
                    assertTrue(spans.all { it.width > 0 })
                    assertTrue(spans.zipWithNext().all { (a, b) -> a.end <= b.start })
                    val left = spans[row.left.lastIndex].end
                    val right = spans[spans.size - row.right.size].start
                    assertEquals(left, width - right)
                    assertTrue(left < right)
                    val pad = spans.subList(row.left.size, spans.size - row.right.size)
                    if (pad.isNotEmpty()) {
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
