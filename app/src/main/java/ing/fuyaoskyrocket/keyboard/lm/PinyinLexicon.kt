// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import java.io.File
import kotlin.math.ln

/** A compact offset index over the shipped FuyaoRime tables. No user DB or live
 * Rime session is opened on the prediction thread. Verify every hash hit. */
internal class PinyinLexicon private constructor(private val tables: List<Table>) {
    private class Table(val bytes: ByteArray) {
        private val index: LongArray

        init {
            val lines = bytes.count { it == LF }
            require(lines <= 850000)
            val offsets = LongArray(lines + 1)
            var count = 0
            var start = 0
            var code = false
            var hash = 0
            for (i in bytes.indices) {
                val b = bytes[i]
                if (b == LF) {
                    start = i + 1
                    code = false
                    hash = 0
                } else if (b == TAB) {
                    if (code && hash != 0 && bytes[start] != '#'.code.toByte() && i - start <= 128) {
                        offsets[count++] = (hash.toLong() shl 32) or start.toLong()
                    }
                    code = !code
                    hash = 0
                } else if (code && b != SPACE) hash = hash * 31 + b
            }
            index = offsets.copyOf(count).apply { sort() }
        }

        fun lookup(key: String, add: (String, Int) -> Unit) {
            val base = key.hashCode().toLong() shl 32
            val result = index.binarySearch(base)
            var i = if (result < 0) -result - 1 else result
            val limit = minOf(index.size, i + 512)
            while (i < limit && index[i] shr 32 == base shr 32) {
                val start = index[i++].toInt()
                var end = start
                while (end < bytes.size && bytes[end] != LF && end - start < 160) end++
                val parts = bytes.decodeToString(start, end).split('\t')
                if (parts.size != 3 || parts[1].replace(" ", "") != key) continue
                val word = parts.first()
                if (word.isEmpty() || word.length > 24 || !word.all { it in '㐀'..'鿿' }) continue
                add(word, parts.last().trim().toIntOrNull()?.coerceAtLeast(1) ?: 1)
            }
        }
    }

    private data class Path(val text: String, val cost: Double)

    /** Keep competing segmentations all the way to the last byte, including
     * alternatives with the same last word. Only complete paths may be committed. */
    fun sentences(raw: String): List<String> {
        if (raw.length !in 4..80 || raw.any { it !in 'a'..'z' }) return emptyList()
        val beams = Array(raw.length + 1) { mutableListOf<Path>() }
        beams[0].add(Path("", 0.0))
        for (start in raw.indices) {
            val beam = beams[start].sortedBy { it.cost }.distinctBy { it.text }.take(8)
            if (beam.isEmpty()) continue
            for (end in start + 1..minOf(raw.length, start + 24)) {
                val key = raw.substring(start, end)
                val words = mutableListOf<Path>()
                for (table in tables) table.lookup(key) { text, frequency ->
                    val penalty = if (text.length == 1) 21.0 else 17.0
                    words.add(Path(text, (penalty - ln(frequency.toDouble())).coerceAtLeast(1.0)))
                }
                for (word in words.sortedBy { it.cost }.take(5)) {
                    for (prefix in beam) beams[end].add(Path(prefix.text + word.text, prefix.cost + word.cost))
                }
            }
        }
        return beams.last().sortedBy { it.cost }.map { it.text }.distinct().take(8)
    }

    /** Corrections are explicitly selectable alternatives, never silent replacements. */
    fun corrections(raw: String): List<String> {
        if (raw.length !in 5..18 || raw.any { it !in 'a'..'z' }) return emptyList()
        val keys = mutableSetOf<String>()
        for (i in 0..raw.length) {
            for (letter in 'a'..'z') keys.add(raw.substring(0, i) + letter + raw.substring(i))
            if (i == raw.length) break
            keys.add(raw.removeRange(i, i + 1))
            if (i < raw.lastIndex) keys.add(raw.replaceRange(i, i + 2, raw.substring(i, i + 2).reversed()))
            for (row in listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")) {
                val position = row.indexOf(raw[i])
                if (position < 0) continue
                for (j in listOf(position - 1, position + 1)) {
                    if (j in row.indices) keys.add(raw.replaceRange(i, i + 1, row[j].toString()))
                }
            }
        }
        val hits = mutableMapOf<String, Int>()
        for (key in keys - raw) for (table in tables) table.lookup(key) { word, weight ->
            if (word.length >= 2) hits[word] = maxOf(weight, hits[word] ?: 0)
        }
        return hits.keys.sortedByDescending { hits[it] }.take(5)
    }

    companion object {
        private const val LF: Byte = 10
        private const val TAB: Byte = 9
        private const val SPACE: Byte = 32
        fun load(dir: File) = PinyinLexicon(listOf("8105", "base").mapNotNull { name ->
            val file = dir.resolve("cn_dicts/$name.dict.yaml")
            if (file.length() !in 1..24000000 || file.canonicalFile.parentFile != dir.canonicalFile.resolve("cn_dicts")) null
            else Table(file.readBytes())
        })
    }
}
