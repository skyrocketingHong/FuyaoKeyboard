// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlin.math.ln1p
import kotlin.math.roundToInt

/** Format 3. One bounded row per request. A missing source remains distinct from rank one. */
internal data class JointInput(val words: List<String>, val values: LongArray) {
    companion object {
        const val COUNT = 16
        const val WIDTH = 65 + 81 + COUNT * 24

        fun pack(encode: (String) -> IntArray, context: String, raw: String, words: List<String>,
                 native: List<String>, frequencies: Map<String, Int>, paths: List<String>,
                 repairs: List<PinyinLexicon.Repair>, scores: Map<String, Float>): JointInput {
            require(raw.length <= 80 && raw.all { it in 'a'..'z' })
            val values = LongArray(WIDTH)
            values[0] = 2
            encode(context).takeLast(64).forEachIndexed { i, id -> values[i+1] = id.toLong() }
            values[65] = 27
            raw.forEachIndexed { i, ch -> values[66+i] = (ch - 'a' + 1).toLong() }
            val kept = mutableListOf<String>()
            for (word in words) {
                val ids = encode(word)
                if (ids.size !in 1..16 || 1 in ids || word in kept) continue
                val offset = 146 + kept.size * 24
                ids.forEachIndexed { i, id -> values[offset+i] = id.toLong() }
                values[offset+16] = (native.indexOf(word) + 1).toLong()
                values[offset+17] = (ln1p((frequencies[word] ?: 0).toDouble()) * 100).roundToInt().toLong()
                values[offset+18] = if (word in paths) 1 else 0
                values[offset+19] = repairs.firstOrNull { it.text == word }?.pattern?.length?.toLong() ?: 0
                values[offset+20] = if (word.length == native.firstOrNull()?.length) 1 else 0
                values[offset+21] = if (word.any { it in 'a'..'z' || it in 'A'..'Z' }) 1 else 0
                values[offset+22] = ((scores[word] ?: 0f).coerceIn(-32f, 0f) * 100).roundToInt().toLong()
                values[offset+23] = if (word in frequencies) 1 else 0
                kept.add(word)
                if (kept.size == COUNT) break
            }
            return JointInput(kept, values)
        }
    }
}

/** Relative evidence plus a separate reject logit, never a text-producing operation. */
internal class JointDecision(input: JointInput, output: FloatArray, scores: Map<String, Float>) {
    val unified = input.values.size == HybridCodec.WIDTH
    private val index = input.words.withIndex().associate { it.value to it.index }
    private val delta = index.mapValues { output[3 * it.value] }
    private val reject = output[1]
    private val completed = index.filterValues { output[it * 3 + 2] > 0 }.keys
    fun complete(word: String) = word in completed
    private val ranked = delta.mapValues { (word, value) -> value + scores.getValue(word) }

    fun adjustment(word: String, first: String): Double {
        val base = delta[first] ?: return 0.0
        if (unified) return ((delta[word] ?: base) - base).toDouble()
        return 0.7 * ((delta[word] ?: base) - base).toDouble().coerceIn(-5.0, 5.0)
    }

    fun accepts(word: String, first: String, margin: Float = 0.55f): Boolean {
        val best = ranked[word] ?: return false
        val initial = ranked[first] ?: return false
        return best > reject && best - initial > margin
    }
}
