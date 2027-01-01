// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime

import java.io.IOException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class RimeInputBusyException : IOException("Rime input is active")

/** Keep the native session reserved between starting an idle sync and joining its worker.
 * A keystroke arriving during maintenance must wait, not fall through as literal input. */
internal class RimeSessionLock {
    private val mutex = Mutex()
    private class Reservation : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Reservation>
    }

    suspend fun <T> withLock(action: suspend () -> T): T {
        val current = coroutineContext[Reservation]
        if (current != null && mutex.holdsLock(current)) return action()
        return mutex.withLock { action() }
    }

    suspend fun <T> whenIdle(idle: () -> Boolean, action: suspend () -> T): T {
        val owner = Reservation()
        if (!mutex.tryLock(owner)) throw RimeInputBusyException()
        try {
            if (!idle()) throw RimeInputBusyException()
            return withContext(owner) { action() }
        } finally {
            mutex.unlock(owner)
        }
    }
}
