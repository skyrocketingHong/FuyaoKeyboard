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

internal fun learningId(text: String) =
    MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).toHexString().take(24)

// Keep dictionary completions separate from ordinary ranking counts. The
// persisted key contains two digests, never the spelling or the editor text.
private fun englishContext(text: String): String? {
    val end = text.takeLast(2)
    if (end.length != 2 || !end.all { it in '㐀'..'鿿' }) return null
    return learningId("en\u0000$end")
}

internal fun mixedLearningKey(context: String, word: String): String? {
    val tail = context.takeLast(2) + word.takeLast(22)
    val ending = tail.takeLastWhile { it in 'a'..'z' || it in 'A'..'Z' }
    if (ending.length !in 3..20) return null
    val pair = englishContext(tail.dropLast(ending.length)) ?: return null
    return learningId(ending.lowercase()) + pair
}

internal fun learnedEndings(context: String, counts: Map<String, Int>): List<String> {
    val pair = englishContext(context) ?: return emptyList()
    return counts.entries.filter { it.key.length == 48 && it.key.endsWith(pair) }
        .sortedByDescending { it.value }.map { it.key.take(24) }
}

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

    private fun keys(context: String, word: String): List<String> {
        val id = learningId(word)
        return if (context.isEmpty()) listOf(id) else listOf(id, id + learningId(context.takeLast(2)))
    }

    @Synchronized fun endings(context: String) = learnedEndings(context, counts)

    @Synchronized fun bonus(context: String, word: String): Double =
        keys(context, word).mapIndexed { i, key -> ln(1.0 + (counts[key] ?: 0)) * if (i == 0) 0.18 else 0.5 }.sum()

    fun record(context: String, word: String) {
        val ticket = ModelPolicy.current
        if (!ModelPolicy.learning(ticket)) return
        KeyboardApplication.getInstance().coroutineScope.launch(writer) {
            runCatching {
                val updates = keys(context, word) + listOfNotNull(mixedLearningKey(context, word))
                synchronized(this@LocalLearning) {
                    if (!ModelPolicy.learning(ticket)) return@launch
                    for (key in updates) counts[key] = minOf((counts.remove(key) ?: 0) + 1, 100)
                    while (counts.size > 2048) counts.remove(counts.keys.first())
                    save()
                }
            }
        }
    }

    suspend fun forget(word: String, ticket: Long) = withContext(writer) {
        if (!ModelPolicy.learning(ticket)) return@withContext
        val id = learningId(word)
        val mixed = mixedLearningKey("", word)
        synchronized(this@LocalLearning) {
            if (counts.keys.removeAll { it.startsWith(id) || it == mixed }) save()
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
