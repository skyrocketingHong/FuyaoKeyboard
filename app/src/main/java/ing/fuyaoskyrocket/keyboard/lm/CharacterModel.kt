// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlin.math.exp
import kotlin.math.ln

/** Mirrors FuyaoKeyboardLM encode_group and candidate_scores. Zero labels mask the prefix and padding. */
internal class CharacterModel(
    private val tokens: List<String>,
    private val length: Int,
    val joint: ((LongArray) -> FloatArray)? = null,
    private val infer: (LongArray, Int, IntArray) -> FloatArray
) {
    private val ids = tokens.withIndex().associate { it.value to it.index }

    init {
        require(length in 2..128 && tokens.size in 5..16384 && ids.size == tokens.size)
        require(tokens.take(4) == listOf("<pad>", "<unk>", "<bos>", "<eos>"))
        require(tokens.drop(4).all { it.codePointCount(0, it.length) == 1 && it.codePointAt(0) !in 0xd800..0xdfff })
    }

    internal fun encode(text: String) = text.codePoints().map { ids[Character.toString(it)] ?: 1 }.toArray()
    private fun prefix(context: String) = intArrayOf(2) + encode(context).takeLast(64)

    fun scores(context: String, choices: List<String>, checkActive: () -> Unit = {}): Map<String, Float> {
        val words = choices.distinct().associateWith(::encode).filterValues {
            it.size in 1..length && 1 !in it
        }
        if (words.isEmpty()) return emptyMap()
        val longest = words.values.maxOf { it.size }
        val start = prefix(context).takeLast(length + 1 - longest)
        return buildMap {
            for (batch in words.entries.chunked(8)) {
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
                batch.forEachIndexed { index, entry -> put(entry.key, values[index]) }
            }
        }
    }

    // FuyaoKeyboardLM orders tokens by training frequency. Limit free generation
    // to common Han, but keep the full vocabulary for scoring real Rime words.
    private val predictable = BooleanArray(tokens.size).also { allowed ->
        var remaining = 3500
        for (id in 4 until tokens.size) {
            if (!Character.isIdeographic(tokens[id].codePointAt(0)) ||
                Character.UnicodeScript.of(tokens[id].codePointAt(0)) != Character.UnicodeScript.HAN) continue
            allowed[id] = true
            if (--remaining == 0) break
        }
    }

    private fun heads(logits: FloatArray): List<Int> {
        val top = mutableListOf<Int>()
        for (id in logits.indices) {
            if (!predictable[id] || top.size == 8 && logits[id] <= logits[top.last()]) continue
            top.add(id)
            top.sortByDescending { logits[it] }
            if (top.size > 8) top.removeAt(8)
        }
        if (top.isEmpty()) return emptyList()
        val peak = logits[top.first()]
        val winner = logits.indices.maxBy { logits[it] }
        // A rare glyph overwhelming every common character indicates an unreliable prefix.
        if (winner >= 4 && logits[winner] - peak > 3f) return emptyList()
        val mass = logits.indices.sumOf { if (predictable[it]) exp((logits[it] - peak).toDouble()) else 0.0 }
        // Avoid filling the bar with the flat tail of a very peaked distribution.
        return top.filter { exp((logits[it] - peak).toDouble()) >= maxOf(0.025, mass * 0.003) }
    }

    private fun next(input: List<Int>, checkActive: () -> Unit): FloatArray {
        checkActive()
        return infer(LongArray(input.size) { input[it].toLong() }, 1, intArrayOf()).also {
            require(it.size == tokens.size && it.all(Float::isFinite))
        }
    }

    internal fun initialCosts(context: String, checkActive: () -> Unit): (String) -> Double {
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

    fun predict(context: String, phrases: Boolean, known: ((String) -> Boolean)? = null,
                checkActive: () -> Unit = {}): List<String> {
        var start = prefix(context).takeLast(length)
        var logits = next(start, checkActive)
        var first = heads(logits)
        if (first.isEmpty() && context.isNotEmpty() && "，" in ids) {
            // Back off to the next clause once. The separator is never committed.
            start = (start + ids.getValue("，")).takeLast(length)
            logits = next(start, checkActive)
            first = heads(logits)
        }
        if (!phrases) return first.map(tokens::get).filterNot { context.endsWith(it + it) }

        if (joint != null && first.isNotEmpty()) return expandPhrases(context, start, first, logits, known, checkActive)

        // Reserve a second character for every head before extending the strongest
        // paths further. Keep the original budget of at most 12 continuation rows.
        val paths = first.map { mutableListOf(it) }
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
        return results.filterNot { context.endsWith(it) }
    }

    private data class Branch(val ids: List<Int>, val word: String, val score: Double)

    private fun expandPhrases(context: String, start: List<Int>, first: List<Int>, logits: FloatArray,
                              known: ((String) -> Boolean)?, checkActive: () -> Unit): List<String> {
        var active = first.map { Branch(listOf(it), tokens[it], (logits[it] - logits[first.first()]).toDouble()) }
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
        return (words + fallback).distinct().take(8)
    }
}
