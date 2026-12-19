// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlin.math.exp

/** Mirrors FuyaoKeyboardLM encode_group and candidate_scores. Zero labels mask the prefix and padding. */
internal class CharacterModel(
    private val tokens: List<String>,
    private val length: Int,
    private val infer: (LongArray, Int, IntArray) -> FloatArray
) {
    private val ids = tokens.withIndex().associate { it.value to it.index }

    init {
        require(length in 2..128 && tokens.size in 5..16384 && ids.size == tokens.size)
        require(tokens.take(4) == listOf("<pad>", "<unk>", "<bos>", "<eos>"))
        require(tokens.drop(4).all { it.codePointCount(0, it.length) == 1 && it.codePointAt(0) !in 0xd800..0xdfff })
    }

    private fun encode(text: String) = text.codePoints().map { ids[Character.toString(it)] ?: 1 }.toArray()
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

    fun predict(context: String, phrases: Boolean, checkActive: () -> Unit = {}): List<String> {
        val prefix = prefix(context).takeLast(length)
        fun next(suffix: List<Int>): FloatArray {
            checkActive()
            val input = (prefix + suffix).takeLast(length)
            return infer(LongArray(input.size) { input[it].toLong() }, 1, intArrayOf()).also {
                require(it.size == tokens.size && it.all(Float::isFinite))
            }
        }
        fun allowed(id: Int) = id >= 4 && Character.isLetter(tokens[id].codePointAt(0))
        val logits = next(emptyList())
        val top = mutableListOf<Int>()
        for (id in 4 until logits.size) {
            if (!allowed(id) || top.size == 3 && logits[id] <= logits[top.last()]) continue
            top.add(id)
            top.sortByDescending { logits[it] }
            if (top.size > 3) top.removeAt(3)
        }
        return top.map { first ->
            val suffix = mutableListOf(first)
            while (phrases && suffix.size < 5) {
                val values = next(suffix)
                val id = values.indices.maxBy { values[it] }
                if (!allowed(id) || suffix.size >= 2 && suffix.takeLast(2).all { it == id }) break
                val confidence = 1.0 / values.sumOf { exp((it - values[id]).toDouble()) }
                if (confidence < 0.4) break
                suffix.add(id)
            }
            suffix.joinToString("") { tokens[it] }
        }
    }
}
