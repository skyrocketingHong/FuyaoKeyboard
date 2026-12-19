// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.util.AtomicFile
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.utils.appContext
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlin.math.ln

/** Only text accepted by this input connection contributes. Never query the editor for training data. */
internal class CommitLearning(private val record: (String, String) -> Unit) {
    private var previous = ""

    fun reset() { previous = "" }

    fun delivered(text: String, accepted: Boolean, enabled: Boolean, access: ModelAccess) {
        if (!accepted || !enabled || access == ModelAccess.Blocked || text.isEmpty()) {
            reset()
            return
        }
        record(previous, text)
        previous = (previous + text.takeLast(2)).takeLast(2)
    }
}

/** Bounded counts only, with separate keys for global frequency and preceding character pairs. */
internal object LocalLearning {
    private val writer = Dispatchers.IO.limitedParallelism(1)
    private val file by lazy { AtomicFile(File(appContext.noBackupFilesDir, "lm-counts")) }
    private val counts by lazy {
        runCatching { Json.decodeFromString<LinkedHashMap<String, Int>>(file.readFully().decodeToString()) }
            .getOrElse { linkedMapOf() }
    }

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).toHexString().take(24)
    private fun keys(context: String, word: String): List<String> {
        val id = hash(word)
        return if (context.isEmpty()) listOf(id) else listOf(id, id + hash(context.takeLast(2)))
    }

    @Synchronized fun bonus(context: String, word: String): Double =
        keys(context, word).mapIndexed { i, key -> ln(1.0 + (counts[key] ?: 0)) * if (i == 0) 0.18 else 0.5 }.sum()

    fun record(context: String, word: String) {
        KeyboardApplication.getInstance().coroutineScope.launch(writer) {
            runCatching {
                val updates = keys(context, word)
                synchronized(this@LocalLearning) {
                    for (key in updates) counts[key] = minOf((counts.remove(key) ?: 0) + 1, 100)
                    while (counts.size > 2048) counts.remove(counts.keys.first())
                    save()
                }
            }
        }
    }

    suspend fun forget(word: String) = withContext(writer) {
        val id = hash(word)
        synchronized(this@LocalLearning) {
            if (counts.keys.removeAll { it.startsWith(id) }) save()
        }
    }

    private fun save() {
        val output = file.startWrite()
        try {
            output.write(Json.encodeToString(counts).encodeToByteArray())
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }

    suspend fun clear() = withContext(writer) {
        synchronized(this@LocalLearning) {
            counts.clear()
            file.delete()
            check(!file.baseFile.exists())
        }
    }
}
