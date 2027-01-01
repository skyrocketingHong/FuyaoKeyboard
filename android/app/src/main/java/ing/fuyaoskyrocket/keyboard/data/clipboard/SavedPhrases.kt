// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data.clipboard

import android.util.AtomicFile
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** Explicitly saved text is independent of clipboard retention, direct boot and Rime backups. */
internal object SavedPhrases {
    private val lock = Mutex()
    private val storage by lazy { AtomicFile(KeyboardApplication.getInstance().noBackupFilesDir.resolve("phrases.json")) }
    private val current = MutableStateFlow<List<String>?>(null)
    val items = current.asStateFlow()

    private fun read(): List<String> = current.value ?: (if (storage.baseFile.exists())
        Json.decodeFromString<List<String>>(storage.readFully().decodeToString(throwOnInvalidSequence = true))
        else emptyList()).also { current.value = it }

    // A private phrase must not appear in a navigation URL or depend on a mutable row index.
    fun editKey(phrase: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(phrase.encodeToByteArray()).toHexString()

    suspend fun <T> stable(block: suspend () -> T): T = lock.withLock { block() }

    suspend fun snapshot() = stable { read().toList() }

    suspend fun backupEstimate() = stable {
        val count = read().size
        ing.fuyaoskyrocket.keyboard.data.PartEstimate(count, if (count > 0) storage.baseFile.length() else 0)
    }

    suspend fun load() = update(null, null)

    suspend fun update(old: String?, new: String?): Int = withContext(Dispatchers.IO) {
        if (KeyboardApplication.getInstance().isDirectBootMode) return@withContext R.string.phrase_problem
        lock.withLock {
            try {
                val items = read()
                if (old == null && new == null) return@withLock R.string.done
                if (old != null && old !in items || new != null && new.isBlank()) return@withLock R.string.phrase_problem
                if (new != old && new in items) return@withLock R.string.phrase_exists
                val updated = revisedPhrases(items, old, new)
                val bytes = Json.encodeToString(updated).encodeToByteArray()
                val stream = storage.startWrite()
                try {
                    stream.write(bytes)
                    storage.finishWrite(stream)
                } catch (failure: IOException) {
                    storage.failWrite(stream)
                    throw failure
                }
                current.value = updated
                R.string.done
            } catch (_: IOException) {
                R.string.phrase_problem
            } catch (_: IllegalArgumentException) {
                R.string.phrase_problem
            }
        }
    }
}

internal fun revisedPhrases(items: List<String>, old: String?, new: String?): List<String> {
    require(old == null || old in items)
    require(new == null || new.isNotBlank() && (new == old || new !in items))
    return items.toMutableList().apply {
        when {
            new == null -> remove(old)
            old == null -> add(0, new)
            else -> set(indexOf(old), new)
        }
    }
}
