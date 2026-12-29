// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction
import org.junit.Assert.*
import org.junit.Test

class SwipeDeleteTest {
    private val sentence = "See you Friday after work"
    private val anchor = sentence.length

    @Test fun reversingTheDragPreservesFridayAndOnlyCommitsOnce() {
        val range = requireNotNull(SwipeDeleteRange.capture(sentence, anchor, 0, anchor, true))
        val drag = KeyAction.SwipeDelete(true)
        var start = anchor
        var commits = 0
        drag.finish = { cancelled -> if (!cancelled) commits++ }
        drag.refresh = { drag.move(44f, 12f, 44f) }
        drag.ready(range.limit) { start = range.start(it) }
        assertEquals(" work", sentence.substring(start))
        assertTrue(drag.move(132f, 12f, 44f))
        assertEquals(" Friday after work", sentence.substring(start))
        assertTrue(drag.move(88f, 12f, 44f))
        assertFalse(drag.move(87f, 12f, 44f))
        assertEquals(" after work", sentence.substring(start))
        assertTrue(range.matches(sentence, start, anchor, 0, start))
        assertEquals(0, commits)
        drag.end(false)
        drag.end(false)
        assertEquals(1, commits)
    }

    @Test fun cancellationAndReturningToOriginNeverDelete() {
        for (cancel in listOf(true, false)) {
            val drag = KeyAction.SwipeDelete(false)
            val stops = mutableListOf<Int>()
            var aborted = false
            drag.finish = { aborted = it }
            drag.ready(3) { stops.add(it) }
            assertTrue(drag.move(100f, 10f, 10f))
            assertFalse(drag.move(60f, 10f, 10f))
            if (!cancel) assertTrue(drag.move(2f, 10f, 10f))
            drag.end(cancel)
            assertTrue(aborted)
            assertEquals(if (cancel) listOf(3) else listOf(3, 0), stops)
            drag.ready(3) { fail("A delayed snapshot cannot reactivate a finished drag") }
            assertFalse(drag.move(10f, 10f, 10f))
        }
    }

    @Test fun verifyBothSidesOfTheActualSelectionAndItsAbsolutePosition() {
        val text = "$sentence!"
        val range = requireNotNull(SwipeDeleteRange.capture(text, anchor, 30, 30 + anchor, true))
        val start = range.start(1)
        val from = start - 30
        assertTrue(range.matches(text, from, anchor, 30, start))
        assertFalse(range.matches(text, from + 1, anchor, 30, start))
        assertFalse(range.matches(text, from, anchor - 1, 30, start))
        assertFalse(range.matches(text, from, anchor, 31, start))
        assertFalse(range.matches(text.replace("work", "home"), from, anchor, 30, start))
        assertFalse(range.matches("$sentence?", from, anchor, 30, start))
    }

    @Test fun rejectStaleCursorAndIncompleteCharactersOnEitherSide() {
        assertNull(SwipeDeleteRange.capture("ab", 1, 0, 2, true))
        assertNull(SwipeDeleteRange.capture("ab", 0, 0, 0, true))
        assertNull(SwipeDeleteRange.capture("a\u0301b", 1, 0, 1, true))
        assertNull(SwipeDeleteRange.capture("👍🏽x", 2, 0, 2, false))
        assertNull(SwipeDeleteRange.capture("👩‍💻", 1, 0, 1, false))
    }
}
