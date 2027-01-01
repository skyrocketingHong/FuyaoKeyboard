// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlin.math.exp
import kotlin.math.ln

internal const val PREDICTION_LIMIT = 16

internal data class Prediction(val text: String, val score: Double)

private val sentenceMarks = mapOf("。" to "。", "." to "。", "？" to "？", "?" to "？", "！" to "！", "!" to "！")

internal fun Prediction.isSentenceMark() = text in sentenceMarks

/** Mirrors FuyaoKeyboardLM encode_group and candidate_scores. Zero labels mask the prefix and padding. */
internal class CharacterModel(
    private val tokens: List<String>,
    internal val length: Int,
    val joint: ((LongArray) -> FloatArray)? = null,
    val codec: HybridCodec? = null,
    private val draft: (() -> FloatArray)? = null,
    private val infer: (LongArray, Int, IntArray) -> FloatArray
) {
    private val ids = tokens.withIndex().associate { it.value to it.index }

    init {
        require(length in 2..(if (codec == null) 128 else 256) && tokens.size in 5..16384 && ids.size == tokens.size)
        require(tokens.take(4) == listOf("<pad>", "<unk>", "<bos>", "<eos>"))
        require(codec != null || tokens.drop(4).all { it.codePointCount(0, it.length) == 1 && it.codePointAt(0) !in 0xd800..0xdfff })
    }

    internal fun encode(text: String) = codec?.encode(text) ?: text.codePoints().map { ids[Character.toString(it)] ?: 1 }.toArray()
    internal fun scoreRight(input: LongArray, rows: Int, targets: IntArray) = infer(input,rows,targets)
    private fun prefix(context: String) = intArrayOf(2) + encode(context).takeLast(if (codec != null) 63 else 64)

    fun scores(context: String, choices: List<String>, checkActive: () -> Unit = {}): Map<String, Float> {
        val words = choices.distinct().associateWith(::encode).filterValues {
            it.size in 1..minOf(length,128) && 1 !in it
        }
        if (words.isEmpty()) return emptyMap()
        val longest = words.values.maxOf { it.size }
        val start = prefix(context).takeLast(length + 1 - longest)
        // Group similar lengths and leading tokens for shared KV branches. Keep
        // the original shortlist order for ranking and tie breaking.
        val grouped = if (codec?.paths?.neural == true) words.entries.sortedWith(
            compareBy({ it.value.size }, { it.value.first() })
        ) else words.entries
        return buildMap {
            for (batch in grouped.chunked(8)) {
                val width = start.size + batch.maxOf { it.value.size } - 1
                val input = LongArray(width * batch.size)
                val targets = IntArray(input.size)
                batch.forEachIndexed { row, (_, word) ->
                    val offset = row * width
                    start.forEachIndexed { j, id -> input[offset + j] = id.toLong() }
                    word.copyInto(targets, offset + start.size - 1)
                    for (j in 0 until word.lastIndex) input[offset + start.size + j] = word[j].toLong()
                }
                checkActive()
                val values = infer(input, batch.size, targets)
                require(values.size == batch.size && values.all(Float::isFinite))
                batch.forEachIndexed { index, entry ->
                    // Native reduction returns a mean per token. Compare mixed segmentations per code point.
                    val unit = if (codec == null) 1f else entry.value.size.toFloat() / entry.key.codePointCount(0, entry.key.length)
                    put(entry.key, values[index] * unit)
                }
            }
        }
    }

    // FuyaoKeyboardLM orders tokens by training frequency. Limit free generation
    // to common Han, but keep the full vocabulary for scoring real Rime words.
    private val predictable = BooleanArray(tokens.size).also { allowed ->
        if (codec != null) {
            for (i in 384 until tokens.size) {
                val word = tokens[i]
                allowed[i] = word.all { it in '㐀'..'鿿' } || word.codePointAt(0) in 0x1f600..0x1f6ff ||
                    word.length >= 2 && word.all { it in 'a'..'z' || it in 'A'..'Z' }
            }
            return@also
        }
        var remaining = 3500
        for (id in 4 until tokens.size) {
            if (!Character.isIdeographic(tokens[id].codePointAt(0)) ||
                Character.UnicodeScript.of(tokens[id].codePointAt(0)) != Character.UnicodeScript.HAN) continue
            allowed[id] = true
            if (--remaining == 0) break
        }
    }

    private data class Heads(val ids: List<Int>, val logTotal: Double, val textMajority: Boolean)

    private fun heads(logits: FloatArray, winner: Int): Heads {
        val top = ArrayList<Int>(PREDICTION_LIMIT + 1)
        val peak = logits[winner]
        var text = 0.0
        var other = 0.0
        for (id in logits.indices) {
            // One stable softmax denominator for both the boundary check and phrase scores.
            val weight = exp((logits[id] - peak).toDouble())
            if (!predictable[id]) {
                other += weight
                continue
            }
            text += weight
            if (top.size == PREDICTION_LIMIT && logits[id] <= logits[top.last()]) continue
            var i = top.size
            while (i > 0 && logits[id] > logits[top[i - 1]]) i--
            top.add(i, id)
            if (top.size > PREDICTION_LIMIT) top.removeAt(PREDICTION_LIMIT)
        }
        val logTotal = peak + ln(text + other)
        // A rare glyph overwhelming every common character indicates an unreliable prefix.
        if (top.isEmpty() || winner >= 4 && peak - logits[top.first()] > 3f) {
            return Heads(emptyList(), logTotal, false)
        }
        // Avoid filling the bar with the flat tail of a very peaked distribution.
        val best = logits[top.first()]
        val minimum = maxOf(ln(0.025) + best, ln(0.003 * text) + peak)
        return Heads(top.takeWhile { logits[it] >= minimum }, logTotal, text > other)
    }

    private fun next(input: List<Int>, checkActive: () -> Unit): FloatArray {
        checkActive()
        return infer(LongArray(input.size) { input[it].toLong() }, 1, intArrayOf()).also {
            require(it.size == tokens.size && it.all(Float::isFinite))
        }
    }

    internal fun initialCosts(context: String, checkActive: () -> Unit,
                              onQuery: ((FloatArray) -> Unit)? = null): (String) -> Double {
        if (codec != null) {
            val ids = prefix(context)
            fun compute(): DoubleArray {
                val logits = next(ids.toList(), checkActive)
                val peak = logits.max()
                val mass = DoubleArray(65536)
                for (id in 384 until tokens.size) {
                    val lead = tokens[id].first()
                    if (lead in '一'..'鿿') mass[lead.code] += exp((logits[id] - peak).toDouble())
                }
                val top = java.util.PriorityQueue<Double>()
                for (value in mass) if (value > 0) {
                    top.add(value)
                    if (top.size > 64) top.poll()
                }
                val cutoff = top.peek() ?: 0.0
                val best = mass.max()
                return DoubleArray(mass.size) { i ->
                    if (mass[i] <= 0 || mass[i] < cutoff) 12.0 else ln(best / mass[i]).coerceAtMost(12.0)
                }
            }
            val costs by lazy { codec.paths?.costs(ids, ::compute) ?: compute() }
            if (codec.paths?.enhanced == true && onQuery != null) {
                val heads = mutableListOf<Pair<Int,Double>>()
                for (i in costs.indices) if (costs[i] < 12) heads.add(i to exp(-costs[i]))
                onQuery(codec.paths.contextQuery(heads.sortedByDescending { it.second }.take(64)))
            }
            return { word -> costs[word.first().code] }
        }
        val costs by lazy {
            val logits = next(prefix(context).takeLast(length), checkActive)
            val peak = logits.max()
            FloatArray(logits.size) { (peak - logits[it]).coerceIn(0f, 12f) }
        }
        return { word -> ids[word.take(1)]?.let { costs[it].toDouble() } ?: 12.0 }
    }

    internal fun runJoint(input: JointInput, checkActive: () -> Unit): FloatArray {
        checkActive()
        return checkNotNull(joint).invoke(input.values).also {
            require(it.size == JointInput.COUNT * 3 && it.all(Float::isFinite))
            checkActive()
        }
    }

    private fun continuations(inputs: List<List<Int>>, checkActive: () -> Unit): List<List<Pair<Int, Double>>> {
        val count = if (joint == null) 1 else 3
        val width = inputs.first().size
        // Bound the intermediate logits for long prefixes, including large vocabularies.
        return inputs.chunked(if (width <= 32) 8 else 4).flatMap { batch ->
            if (batch.size == 1) {
                val logits = next(batch.single(), checkActive)
                val id = logits.indices.maxBy { logits[it] }
                val mass = logits.sumOf { exp((it - logits[id]).toDouble()) }
                val top = mutableListOf<Int>()
                for (i in logits.indices) {
                    if (top.size == count && logits[i] <= logits[top.last()]) continue
                    top.add(i)
                    top.sortByDescending { logits[it] }
                    if (top.size > count) top.removeAt(count)
                }
                return@flatMap listOf(top.map { it to exp((logits[it] - logits[id]).toDouble()) / mass })
            }
            val ids = LongArray(batch.size * width) { batch[it / width][it % width].toLong() }
            checkActive()
            val values = infer(ids, batch.size, intArrayOf())
            require(values.size == batch.size * count * 2)
            batch.indices.map { row ->
                List(count) { column ->
                    val i = (row * count + column) * 2
                    val token = values[i]
                    val id = token.toInt()
                    val probability = values[i+1]
                    require(id in tokens.indices && token == id.toFloat() && probability in 0f..1f)
                    id to probability.toDouble()
                }
            }
        }
    }

    // The dictionary includes both short fragments like 是不 and complete
    // questions like 是不是. Let the model decide whether to extend the fragment.
    private fun String.endsInNegation() = length == 2 && last() in "不没"

    // A stop decision can have no literal token. Resolve it against the same
    // causal logits and return an ordinary tap-only Chinese suggestion.
    private fun sentenceEnd(context: String, logits: FloatArray, token: String? = null): List<Prediction> {
        if (context.isEmpty() || context.last().toString() in sentenceMarks) return emptyList()
        val mark = sentenceMarks[token] ?: when {
            context.endsWith("吗") || context.endsWith("了么") -> "？"
            else -> sentenceMarks.entries.maxBy { (spelling, _) ->
                ids[spelling]?.let { logits[it] } ?: Float.NEGATIVE_INFINITY
            }.value
        }
        return listOf(Prediction(mark, 0.0))
    }

    fun predict(context: String, phrases: Boolean, known: ((String) -> Boolean)? = null,
                checkActive: () -> Unit = {}): List<String> =
        orderPredictions(predictions(context, phrases, known, checkActive), null) { 0.0 }

    fun predictions(context: String, phrases: Boolean, known: ((String) -> Boolean)? = null,
                    checkActive: () -> Unit = {}): List<Prediction> {
        var start = prefix(context).takeLast(length)
        var logits = next(start, checkActive)
        // A literal mark stays first. Only mixed models can also offer text when
        // its combined probability outweighs all punctuation and special tokens.
        val winner = logits.indices.maxBy { logits[it] }
        val boundary = context.isNotEmpty() && (winner == 3 || tokens[winner] in sentenceMarks)
        val mark = if (boundary) sentenceEnd(context, logits, tokens[winner]) else emptyList()
        if (boundary && (winner == 3 || codec == null || mark.isEmpty())) return mark
        val options = heads(logits, winner)
        if (boundary && (!options.textMajority || options.ids.isEmpty())) return mark
        var first = options.ids
        if (first.isEmpty() && codec == null && context.isNotEmpty() && "，" in ids) {
            // Only legacy character models need the rare-glyph fallback. Mixed-token
            // predictions must use the actual prefix, including for the future heads.
            start = (start + ids.getValue("，")).takeLast(length)
            logits = next(start, checkActive)
            first = heads(logits, logits.indices.maxBy { logits[it] }).ids
        }
        if (!phrases) return mark + first.filterNot { context.endsWith(tokens[it] + tokens[it]) }
            .take(PREDICTION_LIMIT - mark.size)
            .map { Prediction(tokens[it], (logits[it] - logits[first.first()]).toDouble()) }

        if (codec != null) return predictMixed(context, start, options, logits, mark, known, checkActive)
        if (joint != null && first.isNotEmpty()) return expandPhrases(context, start, first, logits, known, checkActive)
            .mapIndexed { rank, word -> Prediction(word, -ln(1.0 + rank)) }

        // Reserve the first eight branches for expansion before extending the strongest
        // paths further. Keep the original budget of at most 12 continuation rows.
        val paths = first.take(8).map { mutableListOf(it) }
        val results = first.map(tokens::get).toMutableList()
        var budget = 12
        for (depth in 1..4) {
            // Try to complete a partial word before extending an already usable word.
            val slots = paths.indices.filter { paths[it].size == depth }.sortedBy {
                if (results[it].endsInNegation()) 0 else results[it].length
            }.take(budget)
            if (slots.isEmpty()) break
            budget -= slots.size
            val inputs = slots.map { (start + paths[it]).takeLast(length) }
            val winners = continuations(inputs, checkActive)
            for ((row, slot) in slots.withIndex()) {
                val path = paths[slot]
                val (id, confidence) = winners[row].single()
                if (!predictable[id] || path.size >= 2 && path.takeLast(2).all { it == id }) continue
                if (confidence < 0.15) continue
                val word = path.joinToString("") { tokens[it] } + tokens[id]
                val verified = known?.invoke(word) == true
                if (id == path.last() && !verified) continue
                if (verified || known == null && confidence >= 0.4) results[slot] = word
                // Stop at a verified A-not-A question instead of appending a stray pronoun.
                if (verified && word.length == 3 && word[1] in "不没" && word.first() == word.last()) continue
                if (confidence >= 0.4 || known != null && (!verified || word.endsInNegation())) path.add(id)
            }
        }
        return results.mapIndexed { i, word ->
            Prediction(word, (logits[first[i]] - logits[first.first()]).toDouble())
        }.filterNot { context.endsWith(it.text) }.distinctBy { it.text }
    }

    private data class Branch(val ids: List<Int>, val word: String, val score: Double)

    // Future heads only prioritize branches. Every proposed continuation must
    // also survive the causal model, including when the two heads disagree.
    private fun predictMixed(context: String, start: List<Int>, options: Heads, logits: FloatArray,
                             mark: List<Prediction>,
                             known: ((String) -> Boolean)?, checkActive: () -> Unit): List<Prediction> {
        checkActive()
        val proposal = checkNotNull(draft).invoke()
        require(proposal.size == 34 && proposal.all(Float::isFinite))
        if (proposal[32] > 0.85f) return mark.ifEmpty { sentenceEnd(context, logits) }
        val first = options.ids
        if (first.isEmpty()) return emptyList()
        val candidates = mutableMapOf<String,Double>()
        var current = first.mapNotNull { id ->
            val score = logits[id] - options.logTotal
            val word = tokens[id]
            if (word.length > 12 || score < -6.8 || context.endsWith(word)) null else {
                candidates[word] = score
                Branch(listOf(id),word,score)
            }
        }
        var budget = if (mark.isNotEmpty() || proposal[33] > 0.65f) 4 else 12
        for (depth in 0..3) {
            if (budget == 0 || current.isEmpty()) break
            val batch = current.sortedByDescending { it.score }.take(minOf(budget, 8))
            budget -= batch.size
            val next = continuations(batch.map { start + it.ids },checkActive)
            current = buildList {
                batch.forEachIndexed { index, path ->
                    for ((id,prob) in next[index]) {
                        if (prob < 0.035 || !predictable[id]) continue
                        val extra = tokens[id]
                        val word = path.word + extra
                        if (word.length > 12 || context.endsWith(word) || path.word.endsWith(extra) &&
                            known?.invoke(word) != true) continue
                        val hint = if (depth < 2) (depth*8 until depth*8+8).firstOrNull { proposal[it] == id.toFloat() } else null
                        val score = path.score + ln(prob)
                        val frequent = known?.invoke(word) == true
                        val verified = hint != null && proposal[16+hint] >= 0.05f
                        if (frequent || prob >= 0.42 || verified && prob >= 0.16) {
                            // Mean log probability alone rewards long, predictable tails
                            // even when the first token is unlikely after this prefix.
                            val quality = score / (path.ids.size + 1) - 0.28 * path.ids.size +
                                (if (frequent) 0.24 else 0.0)
                            candidates[word] = maxOf(candidates[word] ?: Double.NEGATIVE_INFINITY, quality)
                        }
                        if (prob >= 0.12 || verified) add(Branch(path.ids + id,word,score + if (verified) 0.18 else 0.0))
                    }
                }
            }
        }
        return mark + candidates.entries.sortedByDescending { it.value }.take(PREDICTION_LIMIT - mark.size)
            .map { Prediction(it.key, it.value) }
    }

    private fun expandPhrases(context: String, start: List<Int>, first: List<Int>, logits: FloatArray,
                              known: ((String) -> Boolean)?, checkActive: () -> Unit): List<String> {
        var active = first.take(8).map { Branch(listOf(it), tokens[it], (logits[it] - logits[first.first()]).toDouble()) }
        val complete = mutableListOf<Branch>()
        var budget = 12
        for (depth in 1..4) {
            if (active.isEmpty() || budget == 0) break
            val batch = active.sortedByDescending { it.score }.take(budget)
            budget -= batch.size
            val next = continuations(batch.map { (start + it.ids).takeLast(length) }, checkActive)
            val pending = mutableListOf<Branch>()
            batch.forEachIndexed { i, path ->
                for ((id, prob) in next[i]) {
                    if (!predictable[id] || prob < 0.035 || path.ids.takeLast(2) == listOf(id, id)) continue
                    val word = path.word + tokens[id]
                    val verified = known?.invoke(word) ?: (prob >= 0.4)
                    if (id == path.ids.last() && !verified) continue
                    val branch = Branch(path.ids + id, word, path.score + ln(prob))
                    if (verified && !context.endsWith(word)) complete.add(branch)
                    if (verified && word.length == 3 && word[1] in "不没" && word.first() == word.last()) continue
                    if (prob >= 0.4 || !verified || word.endsInNegation()) pending.add(branch)
                }
            }
            active = pending
        }
        val candidates = complete.sortedByDescending { it.score / it.ids.size }.take(JointInput.COUNT)
        val words = if (candidates.isEmpty()) emptyList() else {
            val input = JointInput.pack(::encode, context, "", candidates.map { it.word },
                emptyList(), emptyMap(), emptyList(), emptyList(), emptyMap())
            val scores = runJoint(input, checkActive)
            candidates.indices.sortedByDescending { i ->
                val item = candidates[i]
                item.score / item.ids.size + 0.15 * scores[i * 3 + 2].coerceIn(-3f, 3f)
            }.map { candidates[it].word }
        }
        val fallback = first.map(tokens::get).filterNot { head ->
            context.endsWith(head) || words.any { it.startsWith(head) }
        }
        return (words + fallback).distinct().take(PREDICTION_LIMIT)
    }
}
