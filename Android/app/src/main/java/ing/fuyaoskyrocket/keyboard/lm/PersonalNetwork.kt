// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.tanh
import kotlin.random.Random

// The input is a pair of existing, fixed-width digests. This residual is
// independent of the decoder's vocabulary, inference backend and token IDs.
private const val INPUTS = 48
private const val HIDDEN = 8
private const val MAX_WORDS = 2048

@Serializable
internal class PersonalNetwork(
    private val hidden: DoubleArray,
    private val output: Map<String, DoubleArray>
) {
    fun valid(words: Set<String>): Boolean =
        hidden.size == INPUTS * HIDDEN && hidden.all { it in -1.0..1.0 } &&
            output.size <= MAX_WORDS && output.all { (word, head) ->
                word in words && head.size == HIDDEN && head.all { it in -0.5..0.5 }
            }

    private fun features(context: String, key: String) = DoubleArray(INPUTS) { i ->
        val id = if (i < INPUTS / 2) context else key
        if (id.isEmpty()) 0.0 else (id[i % (INPUTS / 2)].digitToInt(16) - 7.5) / 7.5
    }

    private fun encode(x: DoubleArray) = DoubleArray(HIDDEN) { j ->
        var sum = 0.0
        for (i in x.indices) sum += x[i] * hidden[j * INPUTS + i]
        tanh(sum)
    }

    fun score(word: String, context: String, key: String): Double {
        val head = output[word] ?: return 0.0
        return project(head, encode(features(context, key))).coerceIn(-0.6, 0.6)
    }

    private fun project(w: DoubleArray, h: DoubleArray): Double {
        var score = 0.0
        for (j in h.indices) score += w[j] * h[j]
        return score
    }

    companion object {
        fun fit(train: List<Receipt>, base: PersonalModel, check: () -> Unit): PersonalNetwork {
            val random = Random(273)
            val hidden = DoubleArray(INPUTS * HIDDEN) { random.nextDouble(-0.15, 0.15) }
            // Limit memory and avoid assigning the same output to unrelated rare words.
            val counts = mutableMapOf<String, Int>()
            for (r in train) {
                counts[r.word] = (counts[r.word] ?: 0) + 1
                counts[r.rival] = (counts[r.rival] ?: 0) + 1
            }
            val output = counts.entries.filter { it.value >= 2 }.sortedByDescending { it.value }
                .take(MAX_WORDS).associate { it.key to DoubleArray(HIDDEN) }
            val net = PersonalNetwork(hidden, output)
            // Rebuild from retained pairs so a deletion never requires unlearning a gradient.
            repeat(3) { epoch ->
                for ((index, r) in train.withIndex()) {
                    if (index % 64 == 0) check()
                    val chosen = output[r.word] ?: continue
                    val other = output[r.rival] ?: continue
                    val x = net.features(r.context, r.code)
                    val h = net.encode(x)
                    val margin = base.score(r.word, r.context) - base.score(r.rival, r.context) +
                        net.project(chosen, h) - net.project(other, h)
                    val step = 0.035 / ((1 + epoch) * (1.0 + exp(margin)))
                    for (j in h.indices) {
                        val gradient = step * (chosen[j] - other[j]) * (1.0 - h[j] * h[j])
                        for (i in x.indices) {
                            val k = j * INPUTS + i
                            hidden[k] = (hidden[k] + gradient * x[i]).coerceIn(-1.0, 1.0)
                        }
                        chosen[j] = (chosen[j] + step * h[j]).coerceIn(-0.5, 0.5)
                        other[j] = (other[j] - step * h[j]).coerceIn(-0.5, 0.5)
                    }
                }
            }
            return net
        }
    }
}
