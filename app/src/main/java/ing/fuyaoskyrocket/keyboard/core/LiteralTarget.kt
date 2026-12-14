// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.core

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred

enum class LiteralDelivery { Sent, Deferred, Failed }

/** A single editor-bound literal. Only live speech can wait for manual input to finish. */
class LiteralTarget(val live: Boolean = false) {
    private val queued = AtomicBoolean()
    private val completed = CompletableDeferred<LiteralDelivery>()
    val valid get() = !completed.isCompleted
    fun enqueue() = valid && queued.compareAndSet(false, true)
    fun deferIfBusy(busy: Boolean): Boolean {
        if (!live || !busy) return false
        completed.complete(LiteralDelivery.Deferred)
        return true
    }
    fun complete(delivered: Boolean) =
        completed.complete(if (delivered) LiteralDelivery.Sent else LiteralDelivery.Failed)
    suspend fun await() = completed.await()
}
