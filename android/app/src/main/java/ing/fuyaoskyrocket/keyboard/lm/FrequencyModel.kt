// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.util.AtomicFile
import ing.fuyaoskyrocket.keyboard.utils.appContext
import java.io.File
import java.security.MessageDigest
import kotlin.math.ln1p
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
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
            rows: List<Receipt>, usage: Map<String, Int>, blocked: Set<String>, previous: FrequencyWeights? = null
        ): FrequencyWeights {
            val counts = effectiveReceipts(rows).asSequence()
                .filter { it.language in wordLanguages && it.position > 0 && it.word !in blocked }
                .distinctBy { it.key }.groupingBy { it.word }.eachCount().toMutableMap()
            // The writable dictionary already merges imported counts and local use. The
            // recent window can overlap those observations and must never be added twice.
            for ((id, n) in usage) if (n > 0 && id !in blocked) counts[id] = maxOf(counts[id] ?: 0, n)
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
    fun weight(dictionary: String, text: String, preferences: Preferences? = null): Double {
        if (dictionary.isEmpty()) return 0.0
        val key = frequencyKey(dictionary, text)
        val rimeWeight = rime.weights[key] ?: 0.0
        // Keep the Rime prior independent. On native input apply a shared word exactly once:
        // log(1+n) is monotonic, so taking the larger weight also selects the higher frequency.
        if (!dictionary.startsWith("native:")) return rimeWeight
        val local = native.weights[key] ?: 0.0
        if (preferences != null) {
            if (preferences.blocks(key)) return 0.0
            // Rime reports cumulative counters with no trustworthy event times. Once the user
            // forgets this history, only new local selections or an explicit import can restore it.
            val language = frequencyLanguage(dictionary) ?: return local
            if (preferences.reset(language) != Stamp() || key in preferences.removed) return local
        }
        return maxOf(local, rimeWeight)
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

/** The first entry is active. Activation never changes a fit timestamp or the eviction order. */
internal class FrequencyVersions private constructor(val records: List<FrequencyModel>) {
    val current get() = records.firstOrNull()
    val latest get() = records.maxByOrNull { it.updated }

    fun trained(next: FrequencyModel): FrequencyVersions {
        next.validate()
        require(next.native.terms > 0 || next.rime.terms > 0)
        val last = latest
        if (last != null && next.native == last.native && next.rime == last.rime) return this
        val version = if (last != null && next.updated <= last.updated)
            next.copy(updated = Math.addExact(last.updated, 1L)) else next
        return FrequencyVersions(listOf(version) + records.sortedByDescending { it.updated }.take(LIMIT - 1))
    }

    fun edit(version: Long, delete: Boolean): FrequencyVersions {
        require(current?.updated != version)
        val target = records.single { it.updated == version }
        val kept = records.filterNot { it.updated == version }
        return FrequencyVersions(if (delete) kept else listOf(target) + kept.sortedByDescending { it.updated })
    }

    /** A removal can affect an inactive version even if it has already fallen out of the
     * active shortlist. Never keep an unsafe rollback target or fabricate a historical fit. */
    fun invalidate(native: Boolean, removed: Set<String>?): FrequencyVersions {
        val active = current ?: return this
        fun affected(model: FrequencyModel): Boolean = when {
            !native -> model.rime.terms > 0
            removed == null -> model.native.terms > 0
            else -> model.native.weights.keys.any { it in removed }
        }
        val updated = when {
            !affected(active) -> active
            native -> active.copy(native = active.native.without(removed))
            else -> active.copy(rime = FrequencyWeights())
        }
        if (updated.native.terms == 0 && updated.rime.terms == 0) return empty
        val safe = records.drop(1).filterNot(::affected)
        if (updated === active && safe.size == records.size - 1) return this
        return FrequencyVersions(listOf(updated) + safe)
    }

    fun encode() = Json.encodeToString(records).encodeToByteArray()

    companion object {
        const val LIMIT = 5
        val empty = FrequencyVersions(emptyList())

        /** v1 stored one JSON object under the same authenticated key. The first edit upgrades it. */
        fun decode(bytes: ByteArray): FrequencyVersions {
            val text = bytes.decodeToString(throwOnInvalidSequence = true)
            val entries = when (text.firstOrNull { !it.isWhitespace() }) {
                '[' -> Json.decodeFromString<List<FrequencyModel>>(text)
                '{' -> listOf(Json.decodeFromString<FrequencyModel>(text))
                else -> error("Invalid frequency model")
            }
            require(entries.size in 1..LIMIT && entries.distinctBy { it.updated }.size == entries.size)
            for (model in entries) {
                model.validate()
                require(model.native.terms > 0 || model.rime.terms > 0)
            }
            return FrequencyVersions(entries)
        }
    }
}

/** Keep all encrypted, device-local fits and the selection in one atomic replacement. */
internal object FrequencyModelStore {
    private const val PURPOSE = "personal-frequency-v1"
    private const val MAX_BYTES = FrequencyVersions.LIMIT * (4L shl 20)
    private val file get() = AtomicFile(File(appContext.noBackupFilesDir, "$PURPOSE.bin"))
    private val changes = MutableStateFlow(0L)
    val revision = changes.asStateFlow()
    @Volatile private var history: FrequencyVersions? = null
    val current get() = history?.current

    @Synchronized private fun read(): FrequencyVersions {
        history?.let { return it }
        val saved = try {
            val sealed = file.openRead().use { input ->
                require(input.channel.size() in 29L..MAX_BYTES)
                input.readBytes()
            }
            val bytes = TermCipher.openBytes(PURPOSE, sealed)
            try { FrequencyVersions.decode(bytes) } finally { bytes.fill(0) }
        } catch (_: java.io.FileNotFoundException) {
            FrequencyVersions.empty
        } catch (_: Exception) {
            ModelLog.add(ModelEvent.Training, code = "CACHE_READ_FAILED")
            FrequencyVersions.empty
        }
        history = saved
        return saved
    }

    fun load() = read().current
    fun versions() = read().records.toList()

    private fun publish(next: FrequencyVersions) {
        history = next
        changes.value++
    }

    @Synchronized fun clear() {
        publish(FrequencyVersions.empty)
        runCatching { file.delete() }.onFailure { ModelLog.add(ModelEvent.Training, code = "CACHE_CLEAR_FAILED") }
    }

    /** An unavailable derived cache must not roll back an authoritative dictionary edit. */
    @Synchronized fun invalidate(native: Boolean, removed: Set<String>?): FrequencyModel? {
        val prior = read()
        val retained = prior.invalidate(native, removed)
        if (retained.current == null) {
            clear()
            return null
        }
        if (retained !== prior) {
            try {
                write(retained) {}
            } catch (_: Exception) {
                clear()
                return null
            }
        }
        return retained.current
    }

    @Synchronized fun editVersion(version: Long, delete: Boolean): FrequencyModel {
        val next = read().edit(version, delete)
        write(next) {}
        return checkNotNull(next.current)
    }

    @Synchronized fun save(next: FrequencyModel, checkActive: () -> Unit) {
        checkActive()
        val prior = read()
        val trained = prior.trained(next)
        if (trained !== prior) write(trained,checkActive)
    }

    private fun write(next: FrequencyVersions, checkActive: () -> Unit) {
        val bytes = next.encode()
        val sealed = try { TermCipher.sealBytes(PURPOSE, bytes) } finally { bytes.fill(0) }
        require(sealed.size.toLong() in 29L..MAX_BYTES)
        checkActive()
        val destination = file
        val stream = destination.startWrite()
        try {
            stream.write(sealed)
            checkActive()
            destination.finishWrite(stream)
        } catch (failure: Throwable) {
            destination.failWrite(stream)
            throw failure
        }
        publish(next)
    }
}
