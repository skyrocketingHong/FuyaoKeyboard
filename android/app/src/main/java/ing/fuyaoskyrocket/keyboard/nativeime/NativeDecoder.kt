// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import java.util.PriorityQueue

/** A local dictionary supplies both initial candidates and recovery when inference is unavailable.
 * Every returned span is measured in the original keystrokes, including explicit separators. */
internal class NativeDecoder(private val dict: Dictionary) {
    private data class Profile(val method: String, val fuzzy: Set<String>)
    @Volatile private var cache: Pair<Profile, NativeSpelling>? = null

    private data class Arc(val to: Int, val id: Int, val penalty: Int, val corrected: Boolean)
    private data class Prefix(val node: Int, val reading: String, val penalty: Int, val corrected: Boolean)
    private data class Result(val word: NativeWord, val score: Int)

    private fun spelling(method: String, fuzzy: Set<String>): NativeSpelling {
        val key = Profile(method, if (method == "pinyin") fuzzy.toSet() else emptySet())
        cache?.let { if (key == it.first) return it.second }
        return NativeSpelling(dict, method, key.fuzzy).also { cache = key to it }
    }

    fun decode(method: String, raw: String, fuzzy: Set<String>, abbreviate: Boolean, correct: Boolean, limit: Int): List<NativeWord> {
        val root = METHODS[method] ?: return emptyList()
        if (raw.length !in 1..128 || limit <= 0 || raw.any { it.code > 127 }) return emptyList()
        val max = limit.coerceAtMost(2048)
        val input = raw.lowercase()
        if (method == "english") return english(raw, max)
        val kana = if (method == "romaji") Kana.convert(input) else null
        val code = kana?.text ?: input
        if (code.isEmpty() || code.first() == '\'') return emptyList()
        val spelling = spelling(method, fuzzy)
        val repair = method == "pinyin" && correct && code.length in 3..40 &&
            code.any { it in "aeiouv" } && !canSpell(spelling, code)
        val edges = Array(code.length) { start ->
            arcs(spelling, code, start, abbreviate, repair, kana != null)
        }
        val beams = Array(code.length + 1) { mutableListOf<Result>() }
        val prefixes = mutableListOf<Result>()
        val complete = mutableListOf<Result>()
        beams[0].add(Result(NativeWord("", 0), 0))
        var budget = 120_000
        for (start in code.indices) {
            if (beams[start].isEmpty() || budget <= 0) continue
            val paths = beams[start].sortedByDescending { it.score }.distinctBy { it.word.text }.take(4)
            val active = Array(code.length - start + 1) { mutableListOf<Prefix>() }
            active[0].add(Prefix(root, "", 0, false))
            for (offset in active.indices) {
                val batch = active[offset]
                if (batch.isEmpty()) continue
                if (batch.size > 32) batch.sortByDescending { dict.best(it.node) - it.penalty }
                val pos = start + offset
                val consumed = kana?.offsets?.get(pos) ?: pos
                val words = mutableListOf<Result>()
                for (head in batch.take(32)) {
                    if (offset > 0 && consumed > 0) {
                        val width = if (start == 0) minOf(max, if (head.penalty == 0) 2048 else 32) else 4
                        dict.words(head.node, width) { text, score ->
                            val cost = when {
                                root == 0 && method == "pinyin" && head.reading == code -> 11900
                                root == 0 && text.length == 1 -> 16000
                                else -> 14500
                            }
                            words += Result(NativeWord(text, consumed, head.corrected, head.reading), score - cost - head.penalty)
                        }
                    }
                    if (pos == code.length || dict.children(head.node).isEmpty() || budget <= 0) continue
                    for (arc in edges[pos]) {
                        if (--budget <= 0) break
                        if (arc.corrected && head.corrected) continue
                        val node = dict.child(head.node, arc.id)
                        if (node == -1) continue
                        val part = dict.units[arc.id]
                        val reading = if (root == 2 || head.reading.isEmpty()) head.reading + part else head.reading + " " + part
                        active[arc.to - start] += Prefix(node, reading, head.penalty + arc.penalty, head.corrected || arc.corrected)
                    }
                }
                if (words.isEmpty()) continue
                words.sortByDescending { it.score }
                if (start == 0) {
                    if (consumed == raw.length) complete.addAll(words)
                    else prefixes.addAll(words.filterNot { it.word.correction })
                }
                // Keep several competing segmentations. Never drop the suffix on a partial selection.
                for (part in words.take(6)) {
                    for (prev in paths) {
                        if (prev.word.correction && part.word.correction) continue
                        val result = if (start == 0) part else {
                            val join = if (root == 2) "" else " "
                            Result(NativeWord(prev.word.text + part.word.text, consumed,
                                prev.word.correction || part.word.correction, prev.word.reading + join + part.word.reading),
                                prev.score + part.score)
                        }
                        beams[pos].add(result)
                        if (start != 0 && consumed == raw.length) complete.add(result)
                    }
                }
            }
        }
        val result = ArrayList<NativeWord>()
        val seen = HashSet<Pair<String, Int>>()
        fun add(word: NativeWord) {
            if (result.size < max && seen.add(word.text to word.consumed)) result.add(word)
        }
        complete.sortByDescending { it.score }
        val ranked = complete.filterNot { it.word.correction }
        ranked.take(2).forEach { add(it.word) }
        if (kana != null) {
            add(NativeWord(kana.text, kana.offsets.last(), reading = kana.text))
            add(NativeWord(kana.katakana, kana.offsets.last(), reading = kana.text))
        }
        val segments = prefixes.sortedByDescending { it.score + it.word.consumed * 750 }
        if (result.isEmpty()) segments.firstOrNull()?.let { add(it.word) }
        if (ranked.isEmpty() || (ranked.first().score < -11000 &&
                (complete.firstOrNull { it.word.correction }?.score ?: Int.MIN_VALUE) > ranked.first().score)) {
            complete.asSequence().filter { it.word.correction }.distinctBy { it.word.text }.take(2).forEach { add(it.word) }
        }
        ranked.take(8).forEach { add(it.word) }
        segments.take(4).forEach { add(it.word) }
        ranked.forEach { add(it.word) }
        segments.forEach { add(it.word) }
        return result
    }

    /** Complete spellings (including configured fuzzy readings) are never autocorrected. */
    private fun canSpell(index: NativeSpelling, code: String): Boolean {
        val reached = BooleanArray(code.length + 1)
        reached[0] = true
        for (start in code.indices) if (reached[start]) {
            for (end in start + 1..minOf(code.length, start + 7)) {
                if (index.lookup(code.substring(start, end)).any { !it.short }) {
                    reached[if (code.getOrNull(end) == '\'') end + 1 else end] = true
                }
            }
        }
        return reached.last()
    }

    private fun arcs(index: NativeSpelling, code: String, start: Int, abbreviate: Boolean, correct: Boolean, kana: Boolean): List<Arc> {
        val list = mutableListOf<Arc>()
        for (end in start + 1..minOf(start + (if (kana) 1 else 8), code.length)) {
            if (code[end - 1] == '\'') break
            val key = code.substring(start, end)
            val to = if (code.getOrNull(end) == '\'') end + 1 else end
            for (match in index.lookup(key)) {
                if (match.short && (!abbreviate || code.getOrNull(end) == '\'')) continue
                list += Arc(to, match.id, match.cost, false)
            }
            if (end == code.length) {
                for (match in index.incomplete(key)) list += Arc(end, match.id, match.cost, false)
            }
            if (correct && key.length in 2..6) {
                for (edited in edits(key)) {
                    for (match in index.lookup(edited)) {
                        if (match.cost == 0) list += Arc(to, match.id, 5500, true)
                    }
                }
            }
        }
        return list.sortedBy { it.penalty }.distinctBy { it.to to it.id }
    }

    private fun english(raw: String, limit: Int): List<NativeWord> {
        var node = 3
        for (letter in raw.lowercase()) {
            if (letter !in 'a'..'z') return emptyList()
            node = dict.child(node, dict.units.indexOf(letter.toString()))
            if (node == -1) return emptyList()
        }
        val pending = PriorityQueue<Int>(compareByDescending<Int> { dict.best(it) }.thenBy { it })
        pending.add(node)
        val result = mutableListOf<NativeWord>()
        var visited = 0
        while (pending.isNotEmpty() && result.size < limit && visited++ < 4096) {
            val current = pending.remove()
            dict.words(current, 1) { text, _ ->
                val word = when {
                    raw.length > 1 && raw.all { it.isUpperCase() } -> text.uppercase()
                    raw.first().isUpperCase() -> text.replaceFirstChar { it.uppercaseChar() }
                    else -> text
                }
                result += NativeWord(word, raw.length, reading = text)
            }
            for (child in dict.children(current)) pending.add(child)
        }
        return result
    }

    private companion object {
        val nearby = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").flatMap { row ->
            row.indices.map { i -> row[i] to listOfNotNull(row.getOrNull(i - 1), row.getOrNull(i + 1)) }
        }.toMap()

        fun edits(code: String): List<String> = buildList {
            for (i in code.indices) {
                if (i > 0 && code[i - 1] != code[i]) add(code.replaceRange(i - 1, i + 1, "" + code[i] + code[i - 1]))
                for (ch in nearby[code[i]].orEmpty()) add(code.replaceRange(i, i + 1, ch.toString()))
            }
        }
    }
}
