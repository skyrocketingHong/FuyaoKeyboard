// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.os.SystemClock
import android.util.AtomicFile
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Device-only, independently resettable calibration. The backup is already sealed with
 * this installation's key. No touch sequences or per-commit identifiers are written. */
internal object KeyLearning {
    private const val PURPOSE = "key-calibration-v1"
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val app get() = KeyboardApplication.getInstance()
    @Volatile private var state: KeyStatistics? = null
    private class Prior(val ticket: Long, val time: Long, val id: String, val previous: KeyStatistics)
    private var undo: Prior? = null

    fun calibrationFile() = File(app.noBackupFilesDir, "zh-Hans/$PURPOSE.bin")
    private val file get() = AtomicFile(calibrationFile())

    private fun decode(data: ByteArray): KeyStatistics {
        require(data.size in 32..KeyStatistics.MAX_BYTES+28)
        val bytes = TermCipher.openBytes(PURPOSE, data)
        return try { KeyStatistics.decode(bytes) } finally { bytes.fill(0) }
    }

    private fun load(): KeyStatistics = state ?: run {
        val result = if (calibrationFile().exists()) decode(file.readFully()) else KeyStatistics()
        result.also { state = it }
    }

    private fun write(bytes: ByteArray) {
        val target = file
        val stream = target.startWrite()
        try {
            stream.write(bytes)
            target.finishWrite(stream)
        } catch (error: Exception) {
            target.failWrite(stream)
            throw error
        }
    }

    private fun save(next: KeyStatistics) {
        if (next.empty) file.delete() else {
            val bytes = next.encode()
            try { write(TermCipher.sealBytes(PURPOSE,bytes)) } finally { bytes.fill(0) }
        }
        state = next
    }

    fun current(ticket: Long): KeyStatistics? {
        if (!ModelPolicy.keyLearning(ticket) || app.isDirectBootMode) return null
        state?.let { return it }
        app.coroutineScope.launch(io) {
            if (ModelPolicy.keyLearning(ticket)) runCatching { load() }
                .onFailure { ModelLog.add(ModelEvent.Learning, code="KEY_LOAD_FAILED") }
        }
        return KeyStatistics()
    }

    fun delivered(ticket: Long, id: String, update: KeyUpdate?) {
        if (!ModelPolicy.keyLearning(ticket) || app.isDirectBootMode) return
        val time = SystemClock.elapsedRealtime()
        app.coroutineScope.launch(io) {
            if (!ModelPolicy.keyLearning(ticket)) return@launch
            undo = null
            if (update == null) return@launch
            runCatching {
                val base = load()
                if (!ModelPolicy.keyLearning(ticket)) return@launch
                save(base.add(update))
                undo = Prior(ticket,time,id,base)
            }.onFailure { ModelLog.add(ModelEvent.Learning, code="KEY_WRITE_FAILED") }
        }
    }

    fun undo(ticket: Long, id: String) {
        val time = SystemClock.elapsedRealtime()
        app.coroutineScope.launch(io) {
            val last = undo ?: return@launch
            if (!ModelPolicy.keyLearning(ticket) || last.ticket != ticket ||
                last.id != id || time - last.time !in 0L..2500L) return@launch
            runCatching { save(last.previous); undo = null }
                .onFailure { ModelLog.add(ModelEvent.Learning, code="KEY_UNDO_FAILED") }
        }
    }

    suspend fun clear() = withContext(io) {
        file.delete()
        check(!calibrationFile().exists())
        undo = null
        state = KeyStatistics()
    }

    suspend fun snapshot(): ByteArray? = withContext(io) {
        if (calibrationFile().exists()) file.readFully().also { decode(it) } else null
    }

    suspend fun validate(data: ByteArray): Boolean = withContext(io) {
        runCatching { decode(data) }.isSuccess
    }

    suspend fun reloaded() = withContext(io) {
        undo = null
        state = null
        load()
        Unit
    }
}
