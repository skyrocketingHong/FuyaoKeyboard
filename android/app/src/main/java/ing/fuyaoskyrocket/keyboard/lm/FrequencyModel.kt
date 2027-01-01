// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.util.AtomicFile
import ing.fuyaoskyrocket.keyboard.utils.appContext
import java.io.File
import java.security.MessageDigest
import kotlin.math.ln1p
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Match the actual dictionary, independent of profile labels, keyboard layout and UI locale.
 * Unknown Rime codes stay private to that dictionary even when the displayed language matches. */
private fun frequencyLanguage(dictionary: String): String? = when (dictionary) {
    "native:zh-Hans", in ImportedHistory.pinyinDictionaries -> "pinyin"
    "native:jyutping", "fuyao_jyutping", "jyutping", "jyut6ping3" -> "jyutping"
    "native:romaji", "romaji", "japanese", "japanese_romaji", "nihongo" -> "romaji"
    "native:english", "english", "melt_eng", "easy_en" -> "english"
    else -> null
}

private fun frequencyKey(dictionary: String, text: String): String =
    frequencyLanguage(dictionary)?.let { wordId(it, text) } ?: learningId("rime:$dictionary\u0000$text")

@Serializable
internal data class FrequencyWeights(
    val digest: String = "", val terms: Int = 0, val weights: Map<String, Double> = emptyMap()
) {
    /** Keep unaffected languages usable until the next fit. A partial result has no source digest. */
    fun without(ids: Set<String>?): FrequencyWeights {
        if (ids == null) return FrequencyWeights()
        val kept = weights - ids
        return if (kept.size == weights.size) this else FrequencyWeights(terms = kept.size, weights = kept)
    }

    companion object {
        // Bound the learned parameters independently of the user's vocabulary size.
        const val MAX_WEIGHTS = 18000

        /** Cumulative frequencies are observations, never individual selection/negative examples. */
        fun fit(counts: Map<String, Int>, previous: FrequencyWeights? = null): FrequencyWeights {
            if (counts.isEmpty()) return FrequencyWeights()
            val hash = MessageDigest.getInstance("SHA-256")
            val entries = counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            for ((id, n) in entries) hash.update("$id/$n\n".encodeToByteArray())
            val evidence = hash.digest().toHexString()
            if (evidence == previous?.digest) return previous
            val weights = entries.take(MAX_WEIGHTS).associate { it.key to ln1p(it.value.toDouble()).coerceAtMost(5.0) }
            return FrequencyWeights(evidence, counts.size, weights)
        }

        fun native(
            rows: List<Receipt>, usage: Map<String, Int>, blocked: Set<String>, previous: FrequencyWeights? = null,
            imported: ImportedHistory = ImportedHistory.empty
        ): FrequencyWeights {
            val counts = effectiveReceipts(rows).asSequence()
                .filter { it.language in wordLanguages && it.position > 0 && it.word !in blocked }
                .distinctBy { it.key }.groupingBy { it.word }.eachCount().toMutableMap()
            // Persisted counts already include the recent window. Never add it again.
            for ((id, n) in usage) if (n > 0 && id !in blocked) counts[id] = maxOf(counts[id] ?: 0, n)
            imported.contributeTo(counts,blocked)
            return fit(counts, previous)
        }

        fun rime(
            files: List<File>, previous: FrequencyWeights? = null,
            checkActive: () -> Unit = {}
        ): FrequencyWeights {
            val counts = hashMapOf<String, Int>()
            var rows = 0
            for (file in files.distinct()) {
                checkActive()
                val dictionary = file.name.removeSuffix(".userdb.txt")
                val language = frequencyLanguage(dictionary)
                HistoryIndex.visitValidated(file) { _, text, n ->
                    if (++rows % 512 == 0) checkActive()
                    if (!wordAllowed(language ?: "pinyin", text) || technicalTerm(text)) return@visitValidated
                    val key = frequencyKey(dictionary, text)
                    // Rime's counts can include merged peers, aliases, and alternate spellings.
                    counts[key] = maxOf(n, counts[key] ?: 0)
                    require(counts.size <= 200_000)
                }
            }
            return fit(counts, previous)
        }
    }
}

/** A compact prior for existing candidates only. No strings, code mappings or replayable events. */
@Serializable
internal data class FrequencyModel(val updated: Long, val native: FrequencyWeights, val rime: FrequencyWeights) {
    fun weight(dictionary: String, text: String): Double {
        if (dictionary.isEmpty()) return 0.0
        val key = frequencyKey(dictionary, text)
        val rimeWeight = rime.weights[key] ?: 0.0
        // Do not transfer a native dictionary to Rime, whose menu and learning are engine-owned.
        return if (dictionary.startsWith("native:")) maxOf(native.weights[key] ?: 0.0, rimeWeight) else rimeWeight
    }

    fun validate() {
        require(updated > 0)
        for (part in listOf(native, rime)) {
            require(part.weights.size == minOf(part.terms, FrequencyWeights.MAX_WEIGHTS))
            require(part.digest.isEmpty() || part.digest.matches(Regex("[a-f0-9]{64}")))
            require(part.weights.all { (key, weight) -> digest.matches(key) && weight in 0.0..5.0 })
        }
    }
}

/** A device-local derived model, rebuilt from authoritative data after a restore. */
internal object FrequencyModelStore {
    private const val PURPOSE = "personal-frequency-v1"
    private val file get() = AtomicFile(File(appContext.noBackupFilesDir, "$PURPOSE.bin"))
    @Volatile private var model: FrequencyModel? = null
    @Volatile private var loaded = false
    val current get() = model

    @Synchronized fun load(): FrequencyModel? {
        if (loaded) return model
        model = runCatching {
            val source = file
            if (!source.baseFile.exists()) return@runCatching null
            require(source.baseFile.length() in 29L..(4L shl 20))
            val bytes = TermCipher.openBytes(PURPOSE, source.readFully())
            try {
                Json.decodeFromString<FrequencyModel>(bytes.decodeToString()).also { it.validate() }
            } finally { bytes.fill(0) }
        }.getOrNull()
        loaded = true
        return model
    }

    @Synchronized fun clear() {
        model = null
        loaded = true
        runCatching { file.delete() }.onFailure { ModelLog.add(ModelEvent.Training, code = "CACHE_CLEAR_FAILED") }
    }

    /** A correction removes only the affected source. Never abort an authoritative database edit
     * when a derived model cannot be retained. */
    @Synchronized fun invalidate(native: Boolean, removed: Set<String>?): FrequencyModel? {
        val active = load() ?: return null
        val retained = if (native) active.copy(native = active.native.without(removed)) else active.copy(rime = FrequencyWeights())
        if (retained.native.terms == 0 && retained.rime.terms == 0) {
            clear()
            return null
        }
        if (retained != active) {
            try {
                save(retained) {}
            } catch (_: Exception) {
                clear()
                return null
            }
        }
        return retained
    }

    @Synchronized fun save(next: FrequencyModel, checkActive: () -> Unit) {
        next.validate()
        val bytes = Json.encodeToString(next).encodeToByteArray()
        val sealed = try { TermCipher.sealBytes(PURPOSE, bytes) } finally { bytes.fill(0) }
        checkActive()
        val destination = file
        val stream = destination.startWrite()
        try {
            stream.write(sealed)
            checkActive()
            destination.finishWrite(stream)
            model = next
        } catch (failure: Throwable) {
            destination.failWrite(stream)
            throw failure
        }
    }
}
