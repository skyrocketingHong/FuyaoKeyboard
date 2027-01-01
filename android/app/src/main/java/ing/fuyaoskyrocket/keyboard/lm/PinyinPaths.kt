// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ln

/** The trie stores syllables, not all exponentially many abbreviation strings. */
internal class PinyinPaths private constructor(private val root: Node, private val weights: FloatArray?, val enhanced: Boolean) {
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
    private class Word(private val value: String?, val frequency: Int,
                       private val map: KnowledgeLexicon? = null, private val offset: Int = 0) {
        val text: String get() = value ?: checkNotNull(map).word(offset)
        operator fun component1() = text
        operator fun component2() = frequency
    }
    private data class Step(val node: Node, val end: Int, val shortened: Int)
    internal data class Path(val text: String, val cost: Double, val short: Boolean, val frequency: Int,
                             val grade: Int = if (short) 1 else 0, val singles: Int = 0)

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
        private val pathOrder = compareBy<Path> { it.grade }.thenBy { it.cost }.thenBy { it.text }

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

        fun read(file: File, search: File? = null, knowledge: KnowledgeLexicon? = null,
                 experiment: Boolean = false, enhancedSearch: Boolean = experiment || knowledge != null): PinyinPaths {
            val limit = if (experiment) 8 * 1024 * 1024 else LIMIT
            require(file.isFile && file.length() in 1..limit.toLong())
            val source = file.inputStream().use { it.readNBytes(limit + 1) }
            require(source.size <= limit && source.lastOrNull() == 10.toByte())
            val root = Node()
            val seen = HashSet<String>()
            val syllables = HashMap<String, String>()
            val order = compareByDescending<Word> { it.frequency }.thenBy { it.text }

            fun insert(parts: List<String>, entry: Word) {
                var node = root
                for (part in parts) {
                    val next = node.children ?: linkedMapOf<String, Node>().also { node.children = it }
                    node = next.getOrPut(syllables.getOrPut(part) { part }) { Node() }
                    node.frequency = maxOf(node.frequency, entry.frequency)
                }
                val words = node.words ?: mutableListOf<Word>().also { node.words = it }
                if (knowledge != null) {
                    val text = entry.text
                    val old = words.firstOrNull { it.text == text }
                    if (old != null && old.frequency >= entry.frequency) return
                    if (old != null) words.remove(old)
                }
                words.add(entry)
                words.sortWith(order)
                if (words.size > 12) words.removeAt(12)
            }

            val maxRows = if (experiment) 100_000 else 40_000
            for (line in source.decodeToString(throwOnInvalidSequence = true).dropLast(1).splitToSequence('\n')) {
                val (word, code, count) = requireNotNull(row.matchEntire(line)).destructured
                require(seen.size < maxRows && seen.add(word + "\t" + code))
                val frequency = count.toInt()
                val parts = code.split(' ')
                require(parts.size == word.length && frequency <= 10_000_000)
                insert(parts, Word(word, frequency))
            }
            knowledge?.visit { parts, frequency, offset -> insert(parts, Word(null, frequency, knowledge, offset)) }
            root.index()
            return PinyinPaths(root, search?.let(::readWeights), search != null && enhancedSearch)
        }
    }

    val neural get() = weights != null
    private data class Arc(val node: Node, val start: Int, val shortened: Int)
    private data class Cut(val arcs: List<Arc>, val paths: List<Path>)
    private data class History(val raw: String, val previous: Int, val query: FloatArray?, val cuts: List<Cut>)
    private var history: History? = null
    private var contextCosts: Pair<IntArray, DoubleArray>? = null

    fun costs(prefix: IntArray, compute: () -> DoubleArray): DoubleArray {
        if (owner == 0L || !enhanced) return compute()
        contextCosts?.let { if (it.first.contentEquals(prefix)) return it.second }
        return compute().also { contextCosts = prefix.copyOf() to it }
    }
    private var owner = 0L
    private var reduced = false
    val scoreLimit get() = if (neural && reduced) 8 else JointInput.COUNT

    // Called only under the same lock as the decoder. Host replay uses scope zero.
    fun bind(scope: Long, constrained: Boolean = false) {
        if (scope == 0L || scope != owner || reduced != constrained) {
            history = null
            contextCosts = null
        }
        owner = scope
        reduced = constrained
    }

    fun forget(scope: Long) {
        if (scope == owner) bind(0L)
    }

    /** The compatibility profile projects the existing first-character distribution once per context. */
    fun contextQuery(heads: List<Pair<Int, Double>>): FloatArray {
        val table = checkNotNull(weights)
        val query = DoubleArray(DIM)
        var total = 0.0
        for ((id, mass) in heads) {
            val offset = (BUCKETS + id % BUCKETS) * DIM
            for (i in query.indices) query[i] += mass * table[offset + i]
            total += mass
        }
        return FloatArray(DIM) { if (total > 0) (query[it] / total).toFloat() else 0f }
    }

    private fun transition(left: Int, right: Int, query: FloatArray?): Double {
        val table = checkNotNull(weights)
        val a = left % BUCKETS * DIM
        val b = (BUCKETS + right % BUCKETS) * DIM
        var score = 0.0
        for (i in 0 until DIM) score += (table[a + i].toDouble() + (query?.get(i) ?: 0f)) * table[b + i]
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

    // Suffixes can cover fewer abbreviated syllables than a complete word.
    // Keep a bounded opportunity for the latter before pruning the frontier.
    private fun retainArcs(arcs: List<Arc>, capacity: Int): List<Arc> {
        if (!enhanced || arcs.size <= capacity) return arcs.take(capacity)
        val whole = arcs.asSequence().filter { it.start == 0 }.take(8).toList()
        if (whole.isEmpty()) return arcs.take(capacity)
        return whole + arcs.asSequence().filterNot { it in whole }.take(capacity - whole.size).toList()
    }

    /** Each cut depends only on preceding keys. Appending, deleting or replacing a
     * suffix therefore leaves every earlier cut identical to a cold evaluation. */
    private fun lattice(raw: String, context: String, query: FloatArray?, checkActive: () -> Unit): List<Path> {
        val previous = if (context.isEmpty()) 0 else context.codePointBefore(context.length)
        val cached = history?.takeIf { it.previous == previous && it.query.contentEquals(query) }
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
            // Never complete a bare initial. A short chain may form a multi-character
            // spelling under the separate single-character budget.
            val active = edges.sortedWith(arcOrder).distinctBy { it.node to it.start }
            val pending = retainArcs(active.filter { it.node.children != null }, if (reduced) 32 else 64)
            val complete = active.filter { it.node.words != null }
            val (single, multi) = complete.partition { it.shortened > 0 && it.node.words!!.first().text.length == 1 }
            fun trim() {
                if (candidates.size > width * 4) {
                    val best = prune(candidates, width)
                    candidates.clear()
                    candidates.addAll(best)
                }
            }
            for (arc in retainArcs(multi, 64)) for ((word, frequency) in arc.node.words.orEmpty()) {
                val cost = ((if (word.length == 1) 21.0 else 17.0) - ln(frequency.toDouble())).coerceAtLeast(1.0)
                for (prefix in cuts[arc.start].paths) {
                    if (prefix.text.length + word.length > 32) continue
                    val gain = transition(prefix.text.lastOrNull()?.code ?: previous, word.first().code, query)
                    // A complete syllable or a multi-character word ends a run of single initials.
                    candidates.add(Path(prefix.text + word, prefix.cost + cost + 1.25 * arc.shortened - gain,
                        prefix.short || arc.shortened > 0, if (arc.start == 0) frequency else 0))
                }
                trim()
            }
            if (enhanced) for ((start, arcs) in single.groupBy { it.start }) {
                // Bound the frequency shortlist first, then apply the *prefix-specific*
                // transition before retaining eight. Reuse the result for equal boundaries.
                val shortlist = arcs.flatMap { it.node.words.orEmpty() }
                    .sortedWith(compareByDescending<Word> { it.frequency }.thenBy { it.text })
                    .distinctBy { it.text }.take(48)
                val byBoundary = mutableMapOf<Int, List<Pair<Word, Double>>>()
                for (prefix in cuts[start].paths) {
                    if (prefix.singles >= 3 || prefix.text.length >= 32) continue
                    val left = prefix.text.lastOrNull()?.code ?: previous
                    val selected = byBoundary.getOrPut(left) {
                        shortlist.map { entry ->
                            val cost = 21.0 - ln(entry.frequency.toDouble()) -
                                transition(left, entry.text.first().code, query)
                            entry to cost
                        }.sortedWith(compareBy<Pair<Word, Double>> { it.second }.thenBy { it.first.text }).take(8)
                    }
                    for ((item, cost) in selected) {
                        candidates.add(Path(prefix.text + item.text, prefix.cost + cost + 1.25 + 2.0, true,
                            if (start == 0) item.frequency else 0, singles = prefix.singles + 1))
                    }
                    trim()
                }
            }
            cuts.add(Cut(pending, prune(candidates, width)))
        }
        checkActive()
        if (owner != 0L) history = History(raw, previous, query?.copyOf(), cuts)
        val result = prune(cuts.last().paths.filterNot { it.short && it.text.length == 1 }, 24)
        if (!enhanced) return result
        return result + completions(raw, cuts, result, checkActive)
    }

    private fun completions(raw: String, cuts: List<Cut>, existing: List<Path>, checkActive: () -> Unit): List<Path> {
        val alternatives = mutableListOf<Path>()
        val seen = existing.mapTo(hashSetOf()) { it.text }
        // A partial final or one omitted terminal syllable is never fed back
        // into the parse of the next key. Only existing trie leaves qualify.
        for (n in 0..minOf(5, raw.length)) {
            if (n == 1) continue
            val tail = raw.takeLast(n)
            val cut = cuts[raw.length - n]
            val starts = if (n == 0) cut.arcs else cut.arcs + Arc(root, raw.length - n, 0)
            for (arc in starts) {
                checkActive()
                for ((sound, child) in arc.node.children.orEmpty()) {
                    if (n > 0 && (!sound.startsWith(tail) || sound.length - n !in 1..2 || n <= abbreviationLength(sound))) continue
                    for ((text, frequency) in child.words.orEmpty().take(2)) {
                        if ((n == 0 && text.length < 3) || text in seen || text.any { it !in '㐀'..'鿿' }) continue
                        val prefix = cuts[arc.start].paths.firstOrNull() ?: continue
                        if (prefix.text.length + text.length > 32 || prefix.text + text in seen) continue
                        val grade = if (n == 0) 4 else 2
                        alternatives.add(Path(prefix.text + text, prefix.cost + 17 - ln(frequency.toDouble()) + grade,
                            true, if (arc.start == 0) frequency else 0, grade))
                    }
                }
            }
        }
        return alternatives.sortedWith(pathOrder).distinctBy { it.text }.take(2)
    }

    fun search(raw: String, context: String = "", query: FloatArray? = null, checkActive: () -> Unit = {}): List<Path> {
        if (raw.length !in 2..128 || raw.any { it !in 'a'..'z' } && !(enhanced && KnowledgeLexicon.mixed(raw))) return emptyList()
        require(query == null || enhanced && query.size == DIM && query.all { it in -8f..8f })
        if (neural) return lattice(if (enhanced) raw.lowercase() else raw, context, query, checkActive)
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
