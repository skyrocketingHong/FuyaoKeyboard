// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ln

/** The trie stores syllables, not all exponentially many abbreviation strings. */
internal class PinyinPaths private constructor(private val root: Node, private val weights: FloatArray?) {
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

        fun extend(key: String, arc: Arc, out: MutableList<Arc>) {
            val edges = children ?: return
            edges[key]?.let { out.add(Arc(it, arc.start, arc.shortened)) }
            if (key.length > 2 || key.length == 2 && key[1] != 'h') return
            val index = initials
            if (index != null) {
                index[key]?.forEach { out.add(Arc(it, arc.start, arc.shortened + 1)) }
            } else {
                for ((sound, next) in edges) {
                    if (sound.startsWith(key) && abbreviationLength(sound) >= key.length)
                        out.add(Arc(next, arc.start, arc.shortened + 1))
                }
            }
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
        const val SEARCH = "search.bin"
        private const val BUCKETS = 4096
        private const val DIM = 16
        const val SEARCH_BYTES = 2 * BUCKETS * DIM * Float.SIZE_BYTES
        private val arcOrder = compareBy<Arc> { it.shortened }.thenByDescending { it.node.frequency }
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

        private fun readWeights(file: File): FloatArray {
            require(file.isFile && file.length() == SEARCH_BYTES.toLong())
            val bytes = file.inputStream().use { it.readNBytes(SEARCH_BYTES + 1) }
            require(bytes.size == SEARCH_BYTES)
            val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(SEARCH_BYTES / Float.SIZE_BYTES) { data.float.also { require(it in -8f..8f) } }
        }

        fun read(file: File, search: File? = null): PinyinPaths {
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
            return PinyinPaths(root, search?.let(::readWeights))
        }
    }

    val neural get() = weights != null
    private data class Arc(val node: Node, val start: Int, val shortened: Int)
    private data class Cut(val arcs: List<Arc>, val paths: List<Path>)
    private data class History(val raw: String, val previous: Int, val cuts: List<Cut>)
    private var history: History? = null
    private var owner = 0L
    private var reduced = false
    val scoreLimit get() = if (neural && reduced) 8 else JointInput.COUNT

    // Called only under the same lock as the decoder. Host replay uses scope zero.
    fun bind(scope: Long, constrained: Boolean = false) {
        if (scope == 0L || scope != owner || reduced != constrained) history = null
        owner = scope
        reduced = constrained
    }

    fun forget(scope: Long) {
        if (scope == owner) bind(0L)
    }

    private fun transition(left: Int, right: Int): Double {
        val table = checkNotNull(weights)
        val a = left % BUCKETS * DIM
        val b = (BUCKETS + right % BUCKETS) * DIM
        var score = 0.0
        for (i in 0 until DIM) score += table[a + i].toDouble() * table[b + i]
        return score.coerceIn(-3.0, 3.0)
    }

    // Reserve a share for both spellings, then reuse all unspent slots.
    private fun prune(paths: List<Path>, width: Int): List<Path> {
        val sorted = paths.sortedWith(pathOrder).distinctBy { it.text }
        if (sorted.size <= width) return sorted
        val firstShort = sorted.indexOfFirst { it.short }
        if (firstShort < 0) return sorted.take(width)
        val full = minOf(firstShort, maxOf(width / 2, width - (sorted.size - firstShort)))
        return sorted.take(full) + sorted.subList(firstShort, firstShort + width - full)
    }

    /** Each cut depends only on preceding keys. Appending, deleting or replacing a
     * suffix therefore leaves every earlier cut identical to a cold evaluation. */
    private fun lattice(raw: String, context: String, checkActive: () -> Unit): List<Path> {
        val previous = if (context.isEmpty()) 0 else context.codePointBefore(context.length)
        val cached = history?.takeIf { it.previous == previous }
        val common = cached?.raw?.commonPrefixWith(raw)?.length ?: 0
        val cuts = cached?.cuts?.take(common + 1)?.toMutableList()
            ?: mutableListOf(Cut(emptyList(), listOf(Path("", 0.0, false, 0))))
        for (end in common + 1..raw.length) {
            checkActive()
            val edges = mutableListOf<Arc>()
            for (pos in maxOf(0, end - 6) until end) {
                val key = raw.substring(pos, end)
                val cut = cuts[pos]
                if (cut.paths.isNotEmpty()) root.extend(key, Arc(root, pos, 0), edges)
                for (arc in cut.arcs) arc.node.extend(key, arc, edges)
            }
            val width = if (reduced) 8 else minOf(48, 8 + 2 * end)
            val candidates = mutableListOf<Path>()
            // For each start retain competing pronunciations, including incomplete
            // words. A single initial alone cannot stand for an entire Chinese word.
            val active = edges.sortedWith(arcOrder).distinctBy { it.node to it.start }
            val pending = active.filter { it.node.children != null }.take(if (reduced) 32 else 64)
            val complete = active.asSequence().filter { arc ->
                val words = arc.node.words ?: return@filter false
                arc.shortened == 0 || words.first().text.length > 1
            }
            for ((node, start, shortened) in complete.take(64)) {
                val prefixes = cuts[start].paths
                for ((word, frequency) in node.words.orEmpty()) {
                    val cost = ((if (word.length == 1) 21.0 else 17.0) - ln(frequency.toDouble())).coerceAtLeast(1.0)
                    for (prefix in prefixes) {
                        if (prefix.text.length + word.length > 32) continue
                        val gain = transition(prefix.text.lastOrNull()?.code ?: previous, word.first().code)
                        candidates.add(Path(prefix.text + word, prefix.cost + cost + 1.25 * shortened - gain,
                            prefix.short || shortened > 0, if (start == 0) frequency else 0))
                    }
                    if (candidates.size > width * 4) {
                        val best = prune(candidates, width)
                        candidates.clear()
                        candidates.addAll(best)
                    }
                }
            }
            cuts.add(Cut(pending, prune(candidates, width)))
        }
        checkActive()
        if (owner != 0L) history = History(raw, previous, cuts)
        return prune(cuts.last().paths, 24)
    }

    fun search(raw: String, context: String = "", checkActive: () -> Unit = {}): List<Path> {
        if (raw.length !in 2..128 || raw.any { it !in 'a'..'z' }) return emptyList()
        if (neural) return lattice(raw, context, checkActive)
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
