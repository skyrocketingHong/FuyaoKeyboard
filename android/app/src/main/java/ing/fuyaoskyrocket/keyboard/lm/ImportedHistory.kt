// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.rime.backup.RimeSyncArchive
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/** An independently clearable vocabulary. No Rime ticks, editor context, raw codes or training events. */
internal class ImportedHistory private constructor(private val rows: List<Row>) {
    private class Row(val word: String, val count: Int, val full: String, val fly: String, val nine: String)

    data class Receipt(val added: Int, val updated: Int, val duplicates: Int, val skipped: Int, val total: Int)
    val size get() = rows.size

    // Bound the number of results examined on the IME thread even for ambiguous T9 codes.
    private val candidates = HashMap<String, MutableList<String>>().apply {
        for (row in rows.sortedWith(compareByDescending<Row> { it.count }.thenBy { it.word })) {
            for (code in listOf(row.full, row.fly, row.nine)) {
                if (code.isEmpty()) continue
                val group = getOrPut(code) { ArrayList(1) }
                if (group.size < 32 && row.word !in group) group.add(row.word)
            }
        }
    }

    fun lookup(schema: String, raw: String, allowed: (String) -> Boolean): List<String> {
        if (raw.length !in 2..128) return emptyList()
        val id = key(schema, raw.replace("'", "").lowercase())
        return candidates[id].orEmpty().asSequence().filter(allowed).take(8).toList()
    }

    fun merge(snapshots: List<File>, checkActive: () -> Unit = {}): Pair<ImportedHistory, Receipt> {
        require(snapshots.size in 1..4096 && snapshots.sumOf { it.length() } <= 256L shl 20)
        val merged = rows.associateByTo(HashMap()) { it.word to it.full }
        var added = 0
        var updated = 0
        var duplicates = 0
        var skipped = 0
        for (file in snapshots) {
            checkActive()
            val name = RimeSyncArchive.validateLocalSnapshot(file)
            if (name !in pinyinDictionaries) continue
            val rejected = HistoryIndex.visit(file) { spelling, word, count ->
                checkActive()
                val row = parse(spelling, word, count)
                if (row == null) {
                    skipped++
                    return@visit
                }
                val id = row.word to row.full
                val previous = merged[id]
                if (previous == null) {
                    require(merged.size < MAX_ROWS)
                    merged[id] = row
                    added++
                } else if (row.count > previous.count || previous.fly.isEmpty() && row.fly.isNotEmpty()) {
                    merged[id] = Row(word, maxOf(row.count, previous.count), row.full,
                        previous.fly.ifEmpty { row.fly }, row.nine)
                    updated++
                } else duplicates++
            }
            skipped += rejected
        }
        require(added + updated + duplicates > 0)
        val next = if (added + updated == 0) this else ImportedHistory(merged.values.toList())
        return next to Receipt(added, updated, duplicates, skipped, next.size)
    }

    fun encode(): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(rows.size)
            for (row in rows) {
                out.writeUTF(row.word)
                out.writeInt(row.count)
                out.writeUTF(row.full)
                out.writeUTF(row.fly)
                out.writeUTF(row.nine)
            }
        }
        return bytes.toByteArray()
    }

    companion object {
        private const val MAX_ROWS = 100_000
        const val MAX_BYTES = MAX_ROWS * 132 + 4
        val empty = ImportedHistory(emptyList())
        private val pinyinDictionaries = setOf("fuyao_rime", "fuyao_rime.custom", "rime_ice", "luna_pinyin", "wanxiang", "pinyin")
        private val separator = Regex("[ ']+")
        private fun key(schema: String, code: String) = learningId("$schema:$code")
        private fun safe(word: String) = word.length in 2..16 && word.all { it in '㐀'..'鿿' } && safeContent(word)

        private fun parse(spelling: String, word: String, count: Int): Row? {
            if (!safe(word) || spelling.length !in 2..128) return null
            val parts = spelling.trim().lowercase().split(separator)
            val code = parts.joinToString("")
            if (code.length !in word.length..word.length * 6 || code.any { it !in 'a'..'z' }) return null
            if (parts.size > 1 && (parts.size != word.length || parts.any { it.length !in 1..6 })) return null
            // Never infer ambiguous syllable boundaries for Flypy.
            val fly = if (parts.size == word.length) parts.mapNotNull { SpellingAdapter.flyKey(it) }
                .takeIf { it.size == parts.size }?.joinToString("") else null
            return Row(word, count, key("native:pinyin", code), fly?.let { key("native:flypy", it) }.orEmpty(),
                key("native:t9", SpellingAdapter.digits(code)))
        }

        fun decode(bytes: ByteArray): ImportedHistory = DataInputStream(bytes.inputStream()).use { input ->
            require(bytes.size <= MAX_BYTES)
            val count = input.readInt()
            require(count in 0..MAX_ROWS)
            val rows = List(count) {
                Row(input.readUTF(), input.readInt(), input.readUTF(), input.readUTF(), input.readUTF()).also {
                    require(safe(it.word) && it.count > 0 && digest.matches(it.full) &&
                        (it.fly.isEmpty() || digest.matches(it.fly)) && digest.matches(it.nine))
                }
            }
            require(input.read() == -1)
            ImportedHistory(rows)
        }
    }
}
