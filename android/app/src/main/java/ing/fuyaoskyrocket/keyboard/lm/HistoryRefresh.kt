// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.utils.appContext
import java.util.concurrent.atomic.AtomicLong

/** A commit only dirties the local snapshot. No job, history copy or I/O on the input path. */
internal object HistoryRefresh {
    private val changes = AtomicLong()
    val revision get() = changes.get()
    @Volatile private var exported = -1L
    val needsExport get() = exported != revision
    fun changed() { changes.incrementAndGet() }

    // A restore can finish while the regular engine is stopped. Keep pre-restore exports
    // out of the next process until the live databases have been synchronized successfully.
    private val stale get() = appContext.noBackupFilesDir.resolve("rime-history-stale")
    @Volatile private var pending = false
    val snapshotStale get() = pending || stale.exists()

    fun invalidateSnapshot() {
        changed()
        PersonalTraining.rimeChanged()
        markExportPending()
    }

    fun markExportPending() {
        pending = true
        stale.createNewFile()
    }

    fun snapshotReady() {
        if (stale.exists()) check(stale.delete())
        pending = false
        exported = changes.incrementAndGet()
    }
}
