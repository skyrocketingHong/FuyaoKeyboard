// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard

import ing.fuyaoskyrocket.keyboard.input.PredictionBackspace
import org.junit.Assert.*
import org.junit.Test

class PredictionBackspaceTest {
    @Test fun onlyOnePressCanDismissEachVisiblePrediction() {
        val state = PredictionBackspace()
        assertFalse(state.claim(10, busy = true))
        assertTrue(state.claim(10, busy = false))
        assertFalse(state.claim(10, busy = false))
        assertTrue(state.claim(11, busy = false))
    }

    @Test fun aDismissedHoldConsumesRepeatsAndUpButNotTheNextPressOrShortcuts() {
        val state = PredictionBackspace()
        assertTrue(state.hardwareDown(100, 0, true) { state.claim(1, false) })
        for (i in 1..10) assertTrue(state.hardwareDown(100, i, true) { fail(); false })
        assertFalse(state.hardwareUp(99))
        assertTrue(state.hardwareUp(100))
        assertFalse(state.hardwareDown(200, 0, true) { state.claim(1, false) })
        assertFalse(state.hardwareDown(200, 1, true) { fail(); true })
        assertFalse(state.hardwareUp(200))
        assertFalse(state.hardwareDown(300, 0, false) { fail(); true })
    }

    @Test fun deletionReceiptsDoNotReopenPredictionsAfterMultiUnitOrSelectionDeletion() {
        val state = PredictionBackspace()
        state.deletionPending = true
        assertFalse(state.cursorUpdate(6, 6, 6, 6))
        assertTrue(state.cursorUpdate(6, 6, 4, 4))
        assertFalse(state.cursorUpdate(4, 4, 3, 3))
        state.deletionPending = true
        assertTrue(state.cursorUpdate(2, 5, 2, 2))
        state.deletionPending = true
        assertFalse(state.cursorUpdate(2, 2, 7, 7))
    }
}
