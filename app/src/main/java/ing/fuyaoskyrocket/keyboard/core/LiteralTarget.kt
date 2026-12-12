// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.core

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred

/** A single editor-bound literal. Validated both on the engine queue and at event delivery. */
class LiteralTarget {
    private val queued = AtomicBoolean()
    private val completed = CompletableDeferred<Boolean>()
    val valid get() = !completed.isCompleted
    fun enqueue() = valid && queued.compareAndSet(false, true)
    fun complete(delivered: Boolean) = completed.complete(delivered)
    suspend fun await() = completed.await()
}
