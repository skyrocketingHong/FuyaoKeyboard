// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import java.io.File
import kotlin.math.ln

/** The trie stores syllables, not all exponentially many abbreviation strings. */
internal class PinyinPaths private constructor(private val root: Node) {
    private class Node {
        var frequency = 0
        var children: MutableMap<String, Node>? = null
        var words: MutableList<Word>? = null
        private var initials: Map<String, List<Node>>? = null

        // An initial shared by thousands of readings must not allocate thousands of
        // beam entries per key. Full syllables remain reachable even outside the shortlist.
        fun index() {
            val edges = children ?: return
            if (edges.size > 64) {
                val buckets = mutableMapOf<String, MutableList<Node>>()
                for ((sound, child) in edges.entries.sortedByDescending { it.value.frequency }) {
                    for (size in 1..abbreviationLength(sound)) {
                        val list = buckets.getOrPut(sound.take(size)) { mutableListOf() }
                        if (list.size < 64) list.add(child)
                    }
                }
                initials = buckets
            }
            edges.values.forEach(Node::index)
        }

        fun advance(raw: String, pos: Int, short: Int, out: MutableList<Step>) {
            val edges = children ?: return
            val shortcuts = initials
            if (shortcuts == null) {
                for ((sound, child) in edges) {
                    if (raw[pos] != sound[0]) continue
                    if (raw.startsWith(sound, pos)) out.add(Step(child, pos + sound.length, short))
                    for (size in 1..abbreviationLength(sound)) {
                        if (size == 1 || raw.getOrNull(pos + 1) == 'h') out.add(Step(child, pos + size, short + 1))
                    }
                }
            } else {
                for (end in pos + 1..minOf(pos + 6, raw.length)) {
                    val key = raw.substring(pos, end)
                    edges[key]?.let { out.add(Step(it, end, short)) }
                    shortcuts[key]?.forEach { out.add(Step(it, end, short + 1)) }
                }
            }
        }
    }
    private data class Word(val text: String, val frequency: Int)
    private data class Step(val node: Node, val end: Int, val shortened: Int)
    internal data class Path(val text: String, val cost: Double, val short: Boolean, val frequency: Int)

    companion object {
        const val FILE = "paths.tsv"
        const val LIMIT = 2 * 1024 * 1024
        private val row = Regex("([㐀-鿿]{1,12})\t([a-z]{1,6}(?: [a-z]{1,6}){0,11})\t([1-9][0-9]{0,7})")
        private val stepOrder = compareBy<Step> { it.shortened }.thenByDescending { it.end }
            .thenByDescending { it.node.frequency }
        private val pathOrder = compareBy<Path> { it.short }.thenBy { it.cost }.thenBy { it.text }

        private fun abbreviationLength(sound: String) = when {
            sound.length < 2 -> 0
            sound.length > 2 && sound[0] in "zcs" && sound[1] == 'h' -> 2
            else -> 1
        }

        fun read(file: File): PinyinPaths {
            require(file.isFile && file.length() in 1..LIMIT.toLong())
            val source = file.inputStream().use { it.readNBytes(LIMIT + 1) }
            require(source.size <= LIMIT && source.lastOrNull() == 10.toByte())
            val root = Node()
            val seen = HashSet<String>()
            val syllables = HashMap<String, String>()
            for (line in source.decodeToString(throwOnInvalidSequence = true).dropLast(1).splitToSequence('\n')) {
                val (word, code, count) = requireNotNull(row.matchEntire(line)).destructured
                require(seen.size < 40_000 && seen.add(word + "\t" + code))
                val frequency = count.toInt()
                val parts = code.split(' ')
                require(parts.size == word.length && frequency <= 10_000_000)
                var node = root
                for (part in parts) {
                    val next = node.children ?: linkedMapOf<String, Node>().also { node.children = it }
                    node = next.getOrPut(syllables.getOrPut(part) { part }) { Node() }
                    node.frequency = maxOf(node.frequency, frequency)
                }
                val words = node.words ?: mutableListOf<Word>().also { node.words = it }
                words.add(Word(word, frequency))
                words.sortWith(compareByDescending<Word> { it.frequency }.thenBy { it.text })
                if (words.size > 12) words.removeAt(12)
            }
            root.index()
            return PinyinPaths(root)
        }
    }

    fun search(raw: String, checkActive: () -> Unit = {}): List<Path> {
        if (raw.length !in 2..128 || raw.any { it !in 'a'..'z' }) return emptyList()
        val beams = Array(raw.length + 1) { mutableListOf<Path>() }
        beams[0].add(Path("", 0.0, false, 0))
        for (start in raw.indices) {
            if (beams[start].isEmpty()) continue
            checkActive()
            val width = if (raw.length > 24 || beams[start].size > 8) 12 else 8
            val prefixes = beams[start].sortedWith(pathOrder).distinctBy { it.text }.take(width)
            var frontier = listOf(Step(root, start, 0))
            for (depth in 1..minOf(12, raw.length - start)) {
                val edges = mutableListOf<Step>()
                for ((node, pos, short) in frontier) {
                    if (pos < raw.length) node.advance(raw, pos, short, edges)
                }
                if (edges.isEmpty()) break
                checkActive()
                frontier = edges.sortedWith(stepOrder).distinctBy { it.node to it.end }.take(64)
                for ((node, end, shortened) in frontier) {
                    val words = node.words ?: continue
                    // A bare initial can mean hundreds of characters. Require a word for that arc.
                    if (depth == 1 && shortened > 0) continue
                    val bucket = beams[end]
                    for ((word, frequency) in words) {
                        val cost = ((if (depth == 1) 21.0 else 17.0) - ln(frequency.toDouble())).coerceAtLeast(1.0)
                        for (prefix in prefixes) {
                            if (prefix.text.length + word.length > 32) continue
                            bucket.add(Path(prefix.text + word, prefix.cost + cost + 1.25 * shortened,
                                prefix.short || shortened > 0, if (start == 0) frequency else 0))
                        }
                        if (bucket.size > 64) {
                            val kept = bucket.sortedWith(pathOrder).distinctBy { it.text }.take(12)
                            bucket.clear()
                            bucket.addAll(kept)
                        }
                    }
                }
            }
        }
        return beams.last().sortedWith(pathOrder).distinctBy { it.text }.take(8)
    }
}
