// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File

internal enum class ImportStage { Preparing, Reading, Merging, Committing }
internal data class ImportProgress(val stage: ImportStage, val done: Int = 0, val total: Int = 0)

/** A bounded batch, discarded after the native vocabulary transaction. No independent index or writer. */
internal class ImportedHistory private constructor(
    val entries: Collection<Entry>, private val accepted: Int, private val rejected: Int
) {
    data class Receipt(val added: Int, val updated: Int, val duplicates: Int, val skipped: Int, val total: Int)

    internal class Entry(val word: String) {
        val readings = linkedSetOf<String>()
        val codes = linkedSetOf<String>()
        var frequency = 0
        val id = wordId("pinyin",word)

        /** Never turn a cumulative frequency into fake key presses or training comparisons. */
        fun merge(previous: WordDetail?, stamp: Stamp, now: Long, enabled: Boolean, existingCodes: Set<String>): WordDetail {
            require(previous == null || previous.language == "pinyin")
            val next = previous ?: WordDetail("pinyin",emptyList(),manual = enabled,
                derived = false, added = now, stamp = stamp)
            val sounds = (next.readings + readings).distinct()
            val keys = next.fixedCodes + codes + existingCodes
            // An explicit reading edit always remains authoritative. Alternate encodings still
            // match via the native alias index, including v1 digests with no recoverable reading.
            val merged = next.copy(
                manual = enabled || next.manual, derived = if (enabled) false else next.derived,
                readings = sounds, fixedCodes = keys, frequency = maxOf(next.frequency,frequency)
            )
            if (merged == previous) return previous
            return merged.copy(stamp = stamp).also { it.validate() }
        }
    }

    /** Count each native word once. Different readings enrich that word rather than inflating totals. */
    fun apply(
        preferences: Preferences, stamp: Stamp, now: Long, enabled: Boolean,
        previous: (String) -> WordDetail?, exists: (String) -> Boolean,
        put: (Entry, WordDetail) -> Unit, count: () -> Int, progress: (ImportProgress) -> Unit,
        existingCodes: (String) -> Set<String> = { emptySet() }, origin: Preferences? = null
    ): Receipt {
        var added = 0
        var updated = 0
        var ignored = 0
        val size = entries.size
        progress(ImportProgress(ImportStage.Merging,0,size))
        for ((index,entry) in entries.withIndex()) {
            val id = entry.id
            if (preferences.blocks(id) || origin != null && (origin.cleared != preferences.cleared ||
                    origin.removed[id] != preferences.removed[id])) ignored++
            else {
                val prior = previous(id)
                val existsAlready = prior != null || exists(id)
                val keys = if (existsAlready && enabled && prior?.manual != true) existingCodes(id) else emptySet()
                val next = entry.merge(prior,stamp,now,enabled,keys)
                if (next !== prior) {
                    if (existsAlready) updated++ else added++
                    put(entry,next)
                }
            }
            if (index % 64 == 63 || index == size-1) progress(ImportProgress(ImportStage.Merging,index+1,size))
        }
        return Receipt(added,updated,accepted-added-updated-ignored,rejected+ignored,count())
    }

    companion object {
        private const val MAX_ROWS = 100_000
        const val MAX_BYTES = MAX_ROWS * 132 + 4
        val pinyinDictionaries = setOf("fuyao_rime", "fuyao_rime.custom", "rime_ice", "luna_pinyin", "wanxiang", "pinyin")
        private val separator = Regex("[ '’]+")
        private fun safe(word: String) = word.length in 2..16 && word.all { it in '㐀'..'鿿' } && safeContent(word)

        fun read(snapshots: List<File>, progress: (ImportProgress) -> Unit = {}): ImportedHistory {
            require(snapshots.size in 1..4096 && snapshots.sumOf { it.length() } <= 256L shl 20)
            val words = linkedMapOf<String, Entry>()
            var accepted = 0
            var skipped = 0
            var distinct = 0
            for (file in snapshots) {
                progress(ImportProgress(ImportStage.Reading,accepted))
                val supported = file.name.removeSuffix(".userdb.txt") in pinyinDictionaries
                val invalid = HistoryIndex.visitValidated(file) { spelling, word, count ->
                    if (!supported || !safe(word) || spelling.length !in 1..128) {
                        skipped++
                        return@visitValidated
                    }
                    val parts = spelling.trim().lowercase().replace('ü','v').split(separator)
                    val code = parts.joinToString("")
                    if (code.length !in word.length..word.length*6 || code.any { it !in 'a'..'z' } ||
                        (parts.size > 1 && (parts.size != word.length || parts.any { it.length !in 1..6 }))) {
                        skipped++
                        return@visitValidated
                    }
                    val entry = words.getOrPut(word) { Entry(word) }
                    if (entry.readings.add(parts.joinToString(" "))) {
                        require(++distinct <= MAX_ROWS && entry.readings.size <= 16)
                    }
                    entry.frequency = maxOf(entry.frequency,count)
                    if (++accepted % 256 == 0) progress(ImportProgress(ImportStage.Reading,accepted))
                }
                skipped += invalid
            }
            require(accepted > 0)
            progress(ImportProgress(ImportStage.Reading,accepted))
            return ImportedHistory(words.values,accepted,skipped)
        }

        /** Read-only migration of the old encrypted v1 file and its portable backup category. */
        fun decode(bytes: ByteArray, progress: (ImportProgress) -> Unit = {}): ImportedHistory =
            DataInputStream(ByteArrayInputStream(bytes)).use { input ->
                require(bytes.size <= MAX_BYTES)
                val count = input.readInt()
                require(count in 0..MAX_ROWS)
                val words = linkedMapOf<String,Entry>()
                repeat(count) { i ->
                    if (i % 256 == 0) progress(ImportProgress(ImportStage.Reading,i,count))
                    val word = input.readUTF()
                    val n = input.readInt()
                    val full = input.readUTF()
                    val fly = input.readUTF()
                    val nine = input.readUTF()
                    require(safe(word) && n > 0 && digest.matches(full) && digest.matches(nine) &&
                        (fly.isEmpty() || digest.matches(fly)))
                    val entry = words.getOrPut(word) { Entry(word) }
                    entry.frequency = maxOf(n,entry.frequency)
                    entry.codes.add(full)
                    if (fly.isNotEmpty()) entry.codes.add(fly)
                    entry.codes.add(nine)
                    require(entry.codes.size <= 256)
                }
                require(input.read() == -1)
                ImportedHistory(words.values,count,0)
            }
    }
}
