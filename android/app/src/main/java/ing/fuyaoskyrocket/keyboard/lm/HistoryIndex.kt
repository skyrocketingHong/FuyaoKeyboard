// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.rime.backup.RimeSyncArchive
import java.io.File
import java.util.TreeMap

/** Rebuilt from the local, already merged sync export. No timestamp is inferred from Rime ticks.
 * Only short Han phrases can be recalled. Text lives in this in-memory index, never in the ledger. */
internal class HistoryIndex private constructor(private val dictionaries: Map<String, Dictionary>) {
    private class Reading(val text: String?, var count: Int)

    private class Dictionary {
        val counts = HashMap<String, Int>()
        val codes = HashMap<String, Reading>()
        val candidates = HashMap<String, MutableList<Reading>>()
        val phrases = TreeMap<String, Int>()
    }

    val size = dictionaries.values.sumOf { it.counts.size }

    fun count(dictionary: String, code: String, word: String): Int {
        val db = dictionaries[dictionary] ?: return 0
        val key = learningId(word)
        return db.codes[key + learningId(normalize(code))]?.count ?: db.counts[key] ?: 0
    }

    fun lookup(dictionary: String, code: String, allowed: (String) -> Boolean = { true }): List<String> {
        val db = dictionaries[dictionary] ?: return emptyList()
        val key = normalize(code)
        if (key.isEmpty()) return emptyList()
        return db.candidates[learningId(key)].orEmpty().asSequence().mapNotNull { it.text }
            .filter(allowed).take(LIMIT).toList()
    }

    // Never guess which schema owns a phrase when multiple dictionaries are present.
    fun next(context: String): List<String> =
        dictionaries.keys.singleOrNull()?.let { next(context, it) }.orEmpty()

    fun next(context: String, dictionary: String, allowed: (String) -> Boolean = { true }): List<String> {
        val db = dictionaries[dictionary] ?: return emptyList()
        val tail = context.takeLast(8).takeLastWhile { it in '㐀'..'鿿' }
        val result = linkedSetOf<String>()
        for (length in tail.length downTo 2) {
            val prefix = tail.takeLast(length)
            // A synced phrase proves only its own continuation. Never join unrelated dictionary rows.
            val matches = db.phrases.tailMap(prefix).entries.asSequence()
                .takeWhile { it.key.startsWith(prefix) }
                .filter { it.key.length - length in 2..8 }
                .sortedByDescending { it.value }
            for ((word, _) in matches) {
                val suffix = word.substring(length)
                if (suffix !in result && allowed(word) && allowed(suffix)) result.add(suffix)
                if (result.size == LIMIT) return result.toList()
            }
        }
        return result.toList()
    }

    companion object {
        private const val LIMIT = 8
        val empty = HistoryIndex(emptyMap())
        private fun normalize(code: String) = code.filterNot { it.isWhitespace() || it == '\'' }
        private val frequency = Regex("""(?:^|\s)c=(-?\d+)(?:\s|$)""")

        private fun entry(line: String, onRow: (String, String, Int) -> Unit): Boolean {
            if (line.startsWith('#') || line.startsWith("\uFEFF#") || line.isBlank()) return true
            val fields = if (line.length in 5..1024) line.split('\t', limit = 3) else emptyList()
            val count = fields.getOrNull(2)?.let { frequency.find(it)?.groupValues?.get(1)?.toIntOrNull() }
            if (count == null || count <= 0 || fields[0].isBlank() || fields[1].isBlank()) return false
            onRow(fields[0], fields[1], count)
            return true
        }

        /** Call after validating the Rime snapshot header and size. Count unusable data rows only. */
        internal fun visit(file: File, onRow: (String, String, Int) -> Unit): Int =
            file.useLines { lines -> lines.count { !entry(it, onRow) } }

        /** Process each record once. Pending counts are discarded if any metadata check fails. */
        internal fun visitValidated(file: File, onRow: (String, String, Int) -> Unit): Int {
            var rejected = 0
            RimeSyncArchive.validateLocalSnapshot(file) { if (!entry(it, onRow)) rejected++ }
            return rejected
        }

        fun read(snapshots: List<File>): HistoryIndex {
            val dictionaries = mutableMapOf<String, Dictionary>()
            var words = 0
            var readings = 0
            for (file in snapshots.sortedBy { it.name }) {
                val id = RimeSyncArchive.validateLocalSnapshot(file)
                val db = dictionaries.getOrPut(id) { Dictionary() }
                visit(file) { spelling, word, count ->
                    val code = normalize(spelling)
                    if (code.isEmpty()) return@visit
                    val key = learningId(word)
                    val codeId = learningId(code)
                    val encoded = key + codeId
                    val existing = db.codes[encoded]
                    if (existing == null && readings >= 200_000) return@visit
                    val previous = db.counts[key]
                    if (previous == null && words >= 100_000) return@visit
                    if (previous == null) words++
                    val maximum = maxOf(previous ?: 0, count)
                    db.counts[key] = maximum
                    val recall = word.length in 2..16 && word.all { it in '㐀'..'鿿' }
                    if (recall && word.length >= 4) db.phrases[word] = maximum
                    if (existing != null) {
                        existing.count = maxOf(existing.count, count)
                    } else {
                        readings++
                        val reading = Reading(if (recall) word else null, count)
                        db.codes[encoded] = reading
                        if (recall) db.candidates.getOrPut(codeId) { mutableListOf() }.add(reading)
                    }
                }
            }
            val byFrequency = compareByDescending<Reading> { it.count }.thenBy { it.text }
            for (db in dictionaries.values) db.candidates.values.forEach { it.sortWith(byFrequency) }
            return HistoryIndex(dictionaries)
        }
    }
}
