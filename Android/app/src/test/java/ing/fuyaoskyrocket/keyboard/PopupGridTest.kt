// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.popup.PopupGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupGridTest {
    @Test
    fun bottomRowStartsAtTheTriggerAndFillsOutward() {
        val grid = PopupGrid(9, 360, 600, 55, 52, 160, 160, menu = false)
        assertEquals(2, grid.rows)
        assertEquals(listOf(4, 2, 0, 1, 3), (0 until grid.columns).map { grid.index(0, it) })
        assertEquals(0, grid.hit(137f, 104f))
        assertEquals(5, grid.hit(137f, 52f))
        assertEquals(9, grid.hit(1f, 52f)) // Empty position, no character to commit.
        assertNull(grid.hit(-111f, 52f))
    }

    @Test
    fun shortLandscapeGridKeepsEveryAlternativeReachableAtEitherEdge() {
        for (left in listOf(0, 360)) {
            val grid = PopupGrid(34, 400, 207, 55, 52, left, 360 - left, menu = false)
            assertEquals(if (left == 0) 0 else grid.columns - 1, grid.focusColumn)
            assertTrue(grid.rows * grid.cellHeight <= 207)
            assertTrue(grid.columns * grid.cellWidth <= 400)
            val hits = mutableSetOf<Int?>()
            for (row in 0 until grid.rows) {
                for (column in 0 until grid.columns) {
                    val x = (column + .5f) * grid.cellWidth
                    val y = (grid.rows - row - .1f) * grid.cellHeight
                    hits += grid.hit(x, y)
                }
            }
            assertTrue((0 until 34).all { it in hits })
        }
    }

    @Test
    fun returnMenuStaysInOneRowAndSelectsHorizontally() {
        val grid = PopupGrid(3, 120, 100, 48, 48, 0, 80, menu = true)
        assertEquals(1, grid.rows)
        assertEquals(40, grid.cellWidth)
        assertEquals(40, grid.cellHeight)
        assertEquals(2, grid.hit(90f, 250f))
        assertNull(grid.hit(201f, 0f))
    }
}
