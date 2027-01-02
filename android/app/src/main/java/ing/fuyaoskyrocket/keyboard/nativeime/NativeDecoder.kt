// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import java.util.PriorityQueue

internal data class DecoderSource(val dictionary: Dictionary, val boost: Int = 0)

/** Kept only by the composition. No private words are added to the shared index. */
internal class PersonalSource(
    val revision: Long,
    val lookup: (prefix: String, starts: List<Int>) -> List<PersonalEdge>
)

internal class PersonalEdge(val start: Int, val word: NativeWord, val weight: Int)

/** A local dictionary supplies both initial candidates and recovery when inference is unavailable.
 * Every returned span is measured in the original keystrokes, including explicit separators. */
internal class NativeDecoder(sources: List<DecoderSource>) {
    private val sources = sources.sortedByDescending { it.boost }.distinctBy { it.dictionary }
    constructor(dict: Dictionary) : this(listOf(DecoderSource(dict)))

    private data class Profile(val method: String, val fuzzy: Set<String>, val mixed: Boolean)
    private class Trie(val source: DecoderSource, val labels: IntArray) {
        val dict get() = source.dictionary
    }

    // Build spelling edges once across dictionaries. Node numbers and label IDs are file-local.
    private class Index(val profile: Profile, val root: Int, sources: List<DecoderSource>) {
        private val active = sources.filter { !it.dictionary.children(root).isEmpty() }
        val units = active.flatMap { it.dictionary.units }.distinct()
        val spelling = NativeSpelling(units, profile.method, profile.fuzzy, profile.mixed)
        val tries = active.map { source ->
            val local = source.dictionary.units.withIndex().associate { it.value to it.index }
            Trie(source, IntArray(units.size) { local[units[it]] ?: -1 })
        }
    }
    @Volatile private var cache: Index? = null

    private data class Arc(val id: Int, val penalty: Int, val corrected: Boolean = false, val fuzzy: Boolean = false)
    private data class Prefix(
        val trie: Trie, val node: Int, val start: Int, val reading: String = "", val penalty: Int = 0,
        val corrected: Boolean = false, val fuzzy: Boolean = false, val boundaries: List<Int> = emptyList()
    ) {
        val best get() = trie.dict.best(node) + trie.source.boost - penalty
    }

    private data class Result(val word: NativeWord, val score: Int, val exact: Boolean = true, val literal: Boolean = false)
    private data class Column(
        val heads: List<Prefix>, val paths: List<Result>, val prefixes: List<Result>
    )

    /** Only the active composition owns a chart. Dictionary snapshots never retain user keystrokes. */
    class Session {
        private var previous: Search? = null
        internal fun run(decoder: NativeDecoder, method: String, raw: String, fuzzy: Set<String>, abbreviate: Boolean,
                         correct: Boolean, limit: Int, context: String, mixed: Boolean,
                         personal: PersonalSource?): List<NativeWord> {
            val root = METHODS[method] ?: return emptyList()
            val profile = Profile(method, if (method == "pinyin" || method == "t9") fuzzy.toSet() else emptySet(),
                method == "pinyin" && mixed)
            val index = decoder.cache?.takeIf { it.profile == profile } ?: Index(profile, root, decoder.sources)
                .also { decoder.cache = it }
            val next = decoder.Search(index, raw, abbreviate, correct, limit, context.takeLast(2), personal)
            return next.run(previous).also { previous = next }
        }

        fun clear() { previous = null }
    }

    fun decode(method: String, raw: String, fuzzy: Set<String>, abbreviate: Boolean, correct: Boolean,
               limit: Int, context: String = "", mixed: Boolean = false, session: Session? = null,
               personal: PersonalSource? = null): List<NativeWord> {
        if (raw.length !in 1..128 || limit <= 0 || raw.any { it.code > 127 } || raw.first() == '\'') return emptyList()
        val max = limit.coerceAtMost(2048)
        if (method == "english") return english(raw, max)
        return (session ?: Session()).run(this, method, raw, fuzzy, abbreviate, correct, max, context, mixed, personal)
    }

    private inner class Search(
        val index: Index, val raw: String, val abbreviate: Boolean, correct: Boolean, val max: Int, val context: String,
        val personal: PersonalSource?
    ) {
        private val method = index.profile.method
        private val pinyin = method == "pinyin"
        private val mandarin = index.root == 0
        private val mixed = index.profile.mixed
        private val kana = if (method == "romaji") Kana.convert(raw.lowercase()) else null
        private val code = kana?.text ?: raw.lowercase()
        private val repair = pinyin && correct && code.length in 3..40 &&
            raw.all { it in 'a'..'z' || it == '\'' } && code.any { it in "aeiouv" }
        private val valid = !repair || canSpell(index.spelling, code)
        private val columns = ArrayList<Column>(code.length + 1)
        private val contextScores = HashMap<String, Int>()
        private var budget = 0

        fun run(previous: Search?): List<NativeWord> {
            if (code.isEmpty()) return emptyList()
            columns.add(Column(emptyList(), listOf(Result(NativeWord("", 0), 0)), emptyList()))
            // The old last column may have completions. Rebuild it and the separator immediately
            // before any edit. All earlier columns depend exclusively on the unchanged prefix.
            if (previous != null && previous.index === index && kana == null && previous.max == max &&
                previous.abbreviate == abbreviate && previous.repair == repair && previous.valid == valid &&
                previous.context == context && previous.personal?.revision == personal?.revision) {
                val until = raw.commonPrefixWith(previous.raw).length
                if (until > 1) columns.addAll(previous.columns.subList(1, until))
            }
            for (end in columns.size..code.length) columns.add(column(end))
            return ranked()
        }

        private fun column(end: Int): Column {
            if (code.getOrNull(end) == '\'') return Column(emptyList(), emptyList(), emptyList())
            val stop = if (code[end - 1] == '\'') end - 1 else end
            // A per-column limit keeps fresh and incremental searches identical, even
            // for long, highly ambiguous abbreviations or many enabled dictionaries.
            budget = 16_384
            val heads = ArrayList<Prefix>()
            val consumed = kana?.offsets?.get(end) ?: end
            for (at in stop - 1 downTo maxOf(0, stop - if (kana == null) 8 else 1)) {
                if (code[at] == '\'' || budget <= 0) break
                val prior = columns[at]
                if (prior.heads.isEmpty() && prior.paths.isEmpty()) continue
                val edges = arcs(at, stop)
                if (edges.isEmpty()) continue
                if (prior.paths.isNotEmpty()) for (trie in index.tries) {
                    extend(Prefix(trie, index.root, at), at, edges, heads)
                }
                for (head in prior.heads) {
                    if (budget <= 0) break
                    extend(head, at, edges, heads)
                }
            }
            val kept = prune(heads)
            val parts = HashMap<Int, MutableList<Result>>()
            if (consumed > 0) for (head in kept) {
                val dict = head.trie.dict
                if (dict.wordCount(head.node) == 0) continue
                val width = when {
                    head.start != 0 -> 8
                    head.penalty != 0 || end != code.length -> 24
                    else -> maxOf(16, max)
                }
                val bucket = parts.getOrPut(head.start) { mutableListOf() }
                dict.words(head.node, width) { text, score ->
                    if (head.corrected && score < 4200) return@words
                    val latin = mandarin && text.any { it.code < 128 }
                    if (latin && !mixed || mixed && !latin && head.boundaries.any { raw[it].isUpperCase() }) return@words
                    val boundaries = if (latin && head.boundaries.size == text.length)
                        head.boundaries.filterIndexed { i, _ -> i == 0 || text[i - 1].code >= 128 || text[i].code >= 128 }
                    else head.boundaries
                    val word = NativeWord(text, consumed, head.corrected, head.reading, head.fuzzy,
                        inDictionary = true, boundaries = boundaries)
                    val cost = if (mandarin && text.length == 1) 16_000 else 14_500
                    val exact = if (pinyin && head.start == 0 && end == code.length && head.reading == code) 4100 else 0
                    // Common abbreviations often have many equally weighted expansions.
                    // Use continuation counts only to break near ties in that shortlist.
                    val continuation = if (mandarin && head.penalty > 0 && !head.corrected)
                        (32 - dict.children(head.node).count().countLeadingZeroBits()) * 45 else 0
                    bucket.add(Result(word, score + head.trie.source.boost + exact + continuation - cost - head.penalty,
                        head.penalty == 0))
                }
            }
            if (mandarin && personal != null && stop >= 2) {
                // The whole input has its own exact recall and pin policy. Query other reachable
                // starts together, only for columns that were not reused from the previous key.
                val first = if (end == code.length) 1 else 0
                val starts = (first..stop - 2).filter { columns[it].paths.isNotEmpty() }
                if (starts.isNotEmpty()) for (edge in personal.lookup(raw.take(stop), starts)) {
                    if (edge.start !in starts || !mixed && edge.word.text.any { it.code < 128 }) continue
                    val bucket = parts.getOrPut(edge.start) { mutableListOf() }
                    bucket.add(Result(edge.word.copy(consumed = consumed), edge.weight - 14_500))
                }
            }
            if (mixed) addLiterals(parts, end)
            val paths = mutableListOf<Result>()
            val prefixes = mutableListOf<Result>()
            // Competing dictionaries meet at each word boundary. A sentence may change source
            // at every word; duplicate entries cannot multiply their frequency or fill the beam.
            for ((start, words) in parts) {
                val sorted = words.sortedByDescending { it.score }.distinctBy { it.word.text to it.word.correction }
                if (start == 0) {
                    for (entry in sorted) {
                        val scored = if (context.isEmpty()) entry else entry.copy(score = entry.score + transition(context, entry.word.text))
                        paths.add(scored)
                        if (!entry.word.correction && !entry.literal) prefixes.add(scored)
                    }
                } else {
                    for (part in sorted.take(12)) for (prev in columns[start].paths) {
                        // A repair must be the only non-exact edge in the complete input.
                        if (prev.word.correction && !part.exact || part.word.correction && !prev.exact ||
                            part.literal && prev.literal) continue
                        val score = prev.score + part.score + transition(prev.word.text, part.word.text)
                        val join = if (index.root == 2) "" else " "
                        val word = NativeWord(prev.word.text + part.word.text, consumed,
                            prev.word.correction || part.word.correction,
                            prev.word.reading + join + part.word.reading, prev.word.fuzzy || part.word.fuzzy,
                            boundaries = prev.word.boundaries + part.word.boundaries)
                        paths.add(Result(word, score, prev.exact && part.exact, prev.literal || part.literal))
                    }
                }
            }
            paths.sortByDescending { it.score }
            if (end == code.length) return Column(emptyList(), paths, prefixes)
            val distinct = paths.distinctBy { it.word.text to it.word.correction }
            val beam = distinct.filterNot { it.word.correction }.take(8) + distinct.filter { it.word.correction }.take(3)
            return Column(kept.filter { !it.trie.dict.children(it.node).isEmpty() }, beam, prefixes)
        }

        private fun prune(heads: List<Prefix>): List<Prefix> {
            if (heads.size <= 128) return heads
            // The spelling penalty belongs to one arc. Comparing it in isolation always
            // favours restarting a word at the latest initial. Include the path up to each
            // start, then protect a share of the beam for competing word boundaries.
            val ordered = heads.sortedByDescending { it.best + columns[it.start].paths.first().score }
            val counts = IntArray(columns.size)
            val quota = (64 / heads.distinctBy { it.start }.size).coerceIn(1, 16)
            val (reserved, others) = ordered.partition { counts[it.start]++ < quota }
            return reserved + others.take(128 - reserved.size)
        }

        private fun extend(head: Prefix, at: Int, edges: List<Arc>, target: MutableList<Prefix>) {
            for (arc in edges) {
                if (--budget <= 0) return
                if (arc.corrected && head.penalty != 0 || head.corrected && arc.penalty != 0) continue
                val id = head.trie.labels[arc.id]
                if (id < 0) continue
                val node = head.trie.dict.child(head.node, id)
                if (node == -1) continue
                val part = index.units[arc.id]
                val reading = if (index.root == 2 || head.reading.isEmpty()) head.reading + part else head.reading + " " + part
                target.add(Prefix(head.trie, node, head.start, reading, head.penalty + arc.penalty,
                    head.corrected || arc.corrected, head.fuzzy || arc.fuzzy,
                    if (pinyin) head.boundaries + at else emptyList()))
            }
        }

        private fun transition(left: String, right: String): Int {
            if (!mandarin || left.isEmpty() || right.isEmpty()) return 0
            val before = left.takeLast(2)
            val after = right.take(2)
            return contextScores.getOrPut("$before/$after") {
                val association = index.tries.maxOfOrNull { it.dict.context(before, after) } ?: 0
                val syntax = when {
                    // Temporal adverbs prefer a subsequent action; progressive 在 normally
                    // follows a subject. A directional verb can introduce a destination.
                    before.last() in "天晚早午后後时時会會" && after.first() == '再' -> 2600
                    before.last() in "我你他她它们們谁誰" && after.first() in "在要想能会會去来來到先" -> 1200
                    before.last() in "到去回往从從在" && after.length == 2 &&
                        (after.first() in "东西東南北中" || after.last() in "州京城省区區市县縣镇鎮乡鄉村站港路") ->
                        if (before.length == 2 && before.first() in "我你他她们們") 4800 else 2600
                    else -> 0
                }
                association + syntax
            }
        }

        private fun addLiterals(parts: MutableMap<Int, MutableList<Result>>, end: Int) {
            if (raw[end - 1] == '\'') return
            fun literal(at: Int, cost: Int) {
                if (at == 0 && end == raw.length || columns[at].paths.isEmpty()) return
                val text = raw.substring(at, end)
                parts.getOrPut(at) { mutableListOf() }.add(Result(
                    NativeWord(text, end, reading = text, boundaries = listOf(at)), -cost, literal = true))
            }
            if (raw[end - 1] !in 'a'..'z') {
                var at = end - 1
                while (at > 0 && raw[at - 1] !in 'a'..'z' && raw[at - 1] != '\'') at--
                if (end - at <= 20) literal(at, 3500)
            }
            val starts = if (end == raw.length) maxOf(1, end - 12)..end - 2 else 0..0
            for (at in starts) {
                if (end - at !in 2..12 || columns[at].paths.isEmpty()) continue
                val key = raw.substring(at, end)
                if (key.all { it in 'a'..'z' } && sources.any { englishNode(it.dictionary, key).let { node ->
                    node >= 0 && it.dictionary.wordCount(node) > 0
                } }) literal(at, 11500)
            }
        }

        private fun arcs(at: Int, end: Int): List<Arc> {
            val key = code.substring(at, end)
            val spelling = index.spelling
            val special = mixed && (at until end).any { raw[it] !in 'a'..'z' }
            val list = mutableListOf<Arc>()
            for (match in spelling.lookup(key)) {
                if (match.short && (!abbreviate || code.getOrNull(end) == '\'')) continue
                if (special && (key.length != 1 || match.cost != 0)) continue
                list.add(Arc(match.id, match.cost, fuzzy = match.fuzzy))
            }
            if (end == code.length && !special) {
                for (match in spelling.incomplete(key)) list.add(Arc(match.id, match.cost))
            }
            if (repair && key.length >= 2) {
                fun accept(repaired: String, penalty: Int) {
                    for (match in spelling.lookup(repaired)) {
                        if (match.cost == 0 && !match.literal) list.add(Arc(match.id, penalty, true))
                    }
                }
                if (key.length >= 3) for (i in key.indices) {
                    val repeated = i > 0 && key[i] == key[i - 1]
                    if (repeated || !valid) accept(key.removeRange(i, i + 1), if (repeated) 3300 else 6300)
                }
                if (!valid) {
                    for (id in spelling.missingKey(key)) {
                        // A final incomplete syllable already has normal prefix candidates.
                        if (end < code.length || !index.units[id].startsWith(key)) list.add(Arc(id, 5900, true))
                    }
                    for (i in key.indices) {
                        if (i > 0 && key[i - 1] != key[i]) {
                            accept(key.replaceRange(i - 1, i + 1, "" + key[i] + key[i - 1]), 4100)
                        }
                        for (ch in nearby[key[i]].orEmpty()) accept(key.replaceRange(i, i + 1, ch.toString()), 5500)
                    }
                }
            }
            return list.sortedBy { it.penalty }.distinctBy { it.id }
        }

        private fun ranked(): List<NativeWord> {
            val result = ArrayList<NativeWord>()
            val seen = HashSet<Pair<String, Int>>()
            fun add(word: NativeWord) {
                if (result.size < max && seen.add(word.text to word.consumed)) result.add(word)
            }
            val complete = columns.last().paths.filter { it.word.consumed == raw.length }
            val ranked = complete.filterNotTo(ArrayList()) { it.word.correction }
            if (pinyin && abbreviate && ranked.firstOrNull()?.exact == false) preferSupportedJoins(ranked)
            val best = ranked.firstOrNull()
            val repairHits = complete.asSequence().filter { it.word.correction }
                .distinctBy { it.word.text }.take(2).toList()
            val offer = repairHits.isNotEmpty() && (best == null ||
                best.score < -10500 && repairHits.first().score > best.score + 900)
            // If the final syllable is broken, retain the longest confirmed prefix, including
            // phrases formed across dictionary entries. The editor continues with the exact suffix.
            if (best == null || offer && !best.exact) {
                for (pos in columns.lastIndex downTo 1) {
                    val segment = columns[pos].paths.firstOrNull {
                        it.exact && !it.literal && it.word.consumed < raw.length
                    } ?: continue
                    add(segment.word)
                    break
                }
            }
            if (result.isEmpty()) ranked.take(2).forEach { add(it.word) }
            // A stray last key can also start a valid abbreviation. Keep the completions
            // first, but allow an explicit repair back to the preceding exact top choice.
            if (!offer && !valid && best?.exact == false && !best.word.inDictionary && repairHits.isNotEmpty()) {
                val previous = columns[raw.lastIndex].paths.firstOrNull { it.exact }
                val repair = repairHits.first()
                if (repair.word.text == previous?.word?.text && repair.score >= best.score - 2400) add(repair.word)
            }
            // A single syllable can hide a valid alternate segmentation under dozens of
            // homophones. Reserve one early slot for its strongest exact dictionary entry.
            if (pinyin && best != null && best.exact && best.word.boundaries.size == 1) {
                ranked.firstOrNull { it.exact && it.word.inDictionary && it.word.boundaries.size > 1 &&
                    it.score >= best.score - 6000 }?.let { add(it.word) }
            }
            if (kana != null) {
                add(NativeWord(kana.text, kana.offsets.last(), reading = kana.text))
                add(NativeWord(kana.katakana, kana.offsets.last(), reading = kana.text))
            }
            val segments = columns.flatMap { it.prefixes }.filter { it.word.consumed < raw.length }
                .sortedByDescending { it.score + it.word.consumed * 750 }
            if (result.isEmpty()) segments.firstOrNull()?.let { add(it.word) }
            if (offer) repairHits.forEach { add(it.word) }
            ranked.take(8).forEach { add(it.word) }
            segments.take(4).forEach { add(it.word) }
            ranked.forEach { add(it.word) }
            segments.forEach { add(it.word) }
            return result
        }

        private fun preferSupportedJoins(ranked: MutableList<Result>) {
            // Different final word boundaries can corroborate the same abbreviated sentence.
            // Each boundary already deduplicates dictionaries. Count only the strongest
            // alternate split, with a bonus smaller than a dictionary priority step.
            val shortlist = ranked.subList(0, minOf(128, ranked.size))
            val first = HashMap<String, Int>()
            var changed = false
            for ((i, path) in shortlist.withIndex()) {
                val word = path.word
                if (path.exact || path.literal || word.fuzzy || word.inDictionary || word.boundaries.size < 3) continue
                val at = first.putIfAbsent(word.text, i) ?: continue
                if (at < 0) continue
                val prior = shortlist[at]
                if (prior.word.reading != word.reading || prior.word.boundaries != word.boundaries) continue
                first[word.text] = -1
                val bonus = 800 - (prior.score - path.score) / 4
                if (bonus > 0) {
                    shortlist[at] = prior.copy(score = prior.score + bonus)
                    changed = true
                }
            }
            if (changed) shortlist.sortByDescending { it.score }
        }
    }

    /** A valid spelling can only get a duplicate-key suggestion. Never expand fuzzy aliases twice. */
    private fun canSpell(index: NativeSpelling, code: String): Boolean {
        val reached = BooleanArray(code.length + 1)
        reached[0] = true
        for (start in code.indices) if (reached[start]) {
            for (end in start + 1..minOf(code.length, start + 7)) {
                if (index.lookup(code.substring(start, end)).any { !it.short && !it.literal }) {
                    reached[if (code.getOrNull(end) == '\'') end + 1 else end] = true
                }
            }
        }
        return reached.last()
    }

    private fun englishNode(dict: Dictionary, key: String): Int {
        var node = 3
        for (letter in key) {
            if (letter !in 'a'..'z' || dict.children(node).isEmpty()) return -1
            node = dict.child(node, dict.units.indexOf(letter.toString()))
            if (node == -1) return -1
        }
        return node
    }

    private fun english(raw: String, limit: Int): List<NativeWord> {
        data class Node(val source: DecoderSource, val id: Int) {
            val priority get() = source.dictionary.best(id) + source.boost
        }
        val pending = PriorityQueue<Node>(compareByDescending<Node> { it.priority }.thenBy { it.id })
        val key = raw.lowercase()
        for (source in sources) {
            val node = englishNode(source.dictionary, key)
            if (node != -1) pending.add(Node(source, node))
        }
        val result = linkedMapOf<String, NativeWord>()
        var visited = 0
        while (pending.isNotEmpty() && result.size < limit && visited++ < 4096) {
            val (source, current) = pending.remove()
            source.dictionary.words(current, 1) { text, _ ->
                val word = when {
                    raw.length > 1 && raw.all { it.isUpperCase() } -> text.uppercase()
                    raw.first().isUpperCase() -> text.replaceFirstChar { it.uppercaseChar() }
                    else -> text
                }
                result.putIfAbsent(word, NativeWord(word, raw.length, reading = text, inDictionary = true))
            }
            for (child in source.dictionary.children(current)) pending.add(Node(source, child))
        }
        return result.values.toList()
    }

    private companion object {
        val nearby = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").flatMap { row ->
            row.indices.map { i -> row[i] to listOfNotNull(row.getOrNull(i - 1), row.getOrNull(i + 1)) }
        }.toMap()
    }
}
