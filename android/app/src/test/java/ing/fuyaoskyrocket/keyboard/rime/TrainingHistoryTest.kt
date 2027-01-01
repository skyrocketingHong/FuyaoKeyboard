// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime

import ing.fuyaoskyrocket.keyboard.core.canReserveIdleSession
import ing.fuyaoskyrocket.keyboard.lm.ObservedHistory
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TrainingHistoryTest {
    @Test fun settingsCanHoldAnIdleEditorWithoutBlockingTraining() {
        fun allowed(
            training: Boolean = true, owner: Boolean = true, typing: Boolean = false,
            composing: Boolean = false, busy: Boolean = false, editor: Boolean = true
        ) = canReserveIdleSession(training, owner, editor, typing, composing, busy)

        assertTrue(allowed())
        assertFalse(allowed(training = false))
        assertFalse(allowed(owner = false))
        assertFalse(allowed(typing = true))
        assertFalse(allowed(composing = true))
        assertFalse(allowed(busy = true))
        assertTrue(allowed(training = false, owner = false, editor = false))
        assertFalse(allowed(editor = false, composing = true))
    }

    @Test fun manualTrainingWaitsForTransientBusyThenConsumesOnlyOneSnapshot() = runBlocking {
        var waiting = 0
        var checks = 0
        var reads = 0
        val result = awaitTrainingSlot(true, { waiting++ }) {
            if (++checks == 1) throw RimeInputBusyException()
            reads++
            "snapshot"
        }
        assertEquals("snapshot", result)
        assertEquals(1, waiting)
        assertEquals(1, reads)
    }

    @Test fun cancellationAndAutomaticWorkDoNotRepeatOrReadWhileBusy() = runBlocking {
        var calls = 0
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            awaitTrainingSlot(true, {}) {
                calls++
                throw RimeInputBusyException()
            }
        }
        job.cancelAndJoin()
        assertEquals(1, calls)
        val busy = runCatching {
            awaitTrainingSlot(false, { fail() }) {
                calls++
                throw RimeInputBusyException()
            }
        }
        assertTrue(busy.exceptionOrNull() is RimeInputBusyException)
        assertEquals(2, calls)
        val failure = runCatching {
            awaitTrainingSlot(true, { fail() }) { error("damaged") }
        }
        assertTrue(failure.exceptionOrNull() is IllegalStateException)
    }

    @Test fun onlyFailedSourcesNeedToBeReadAgain() {
        val capture = ObservedHistory(native = 5L, rime = 6L)
        assertEquals(capture, capture.completed(nativeReady = true, rimeReady = true))
        val retryNative = capture.completed(nativeReady = false, rimeReady = true)
        assertNotEquals(capture.native, retryNative.native)
        assertEquals(capture.rime, retryNative.rime)
        val retryRime = capture.completed(nativeReady = true, rimeReady = false)
        assertEquals(capture.native, retryRime.native)
        assertNotEquals(capture.rime, retryRime.rime)
        val merged = capture.copy(native = 7L)
        assertNotEquals(capture,merged)
        assertEquals(capture.rime,merged.rime)
    }
}
