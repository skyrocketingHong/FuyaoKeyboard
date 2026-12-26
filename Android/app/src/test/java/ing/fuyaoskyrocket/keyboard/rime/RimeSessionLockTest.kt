// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class RimeSessionLockTest {
    @Test fun neverInterruptsAnExistingCompositionOrKey() = runBlocking {
        val lock = RimeSessionLock()
        assertTrue(runCatching { lock.whenIdle({ false }) { fail() } }.exceptionOrNull() is RimeInputBusyException)
        lock.withLock {
            assertTrue(runCatching { lock.whenIdle({ true }) { fail() } }.exceptionOrNull() is RimeInputBusyException)
        }
        assertEquals("ok", lock.whenIdle({ true }) { "ok" })
    }

    @Test fun newInputWaitsForNativeWorkButNotExport() = runBlocking {
        withTimeout(5000) {
            val lock = RimeSessionLock()
            val joined = CompletableDeferred<Unit>()
            val canFinish = CompletableDeferred<Unit>()
            val order = mutableListOf<String>()
            val work = launch {
                lock.whenIdle({ true }) {
                    withContext(NonCancellable + Dispatchers.IO) { lock.withLock { order += "start" } }
                    joined.complete(Unit)
                    canFinish.await()
                    lock.withLock { order += "join" }
                }
            }
            joined.await()
            val input = launch(start = CoroutineStart.UNDISPATCHED) { lock.withLock { order += "key" } }
            assertFalse(input.isCompleted)
            canFinish.complete(Unit)
            work.join()
            input.join()
            assertEquals(listOf("start", "join", "key"), order)
        }
    }
}
