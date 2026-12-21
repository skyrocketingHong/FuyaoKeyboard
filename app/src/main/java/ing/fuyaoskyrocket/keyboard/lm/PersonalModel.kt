// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.ln1p

@Serializable internal data class PersonalModel(
    val version: Long, val weights: Map<String, Double>, val samples: Int, val validation: Int,
    val before: Double, val after: Double, val millis: Long, val format: Int = 1
) {
    fun score(word: String, context: String) = ((weights[word] ?: 0.0) +
        (if (context.isEmpty()) 0.0 else weights[word + context] ?: 0.0)).coerceIn(-1.5,1.5)
    val passed get() = validation >= 4 && after.isFinite() && after < before - 1e-6
}

internal fun personalPairs(receipts: List<Receipt>): List<Receipt> {
    val withdrawn = receipts.filter { it.undo }.mapTo(hashSetOf()) { Triple(it.key.source, it.time, it.word) }
    return receipts.filter {
        it.position > 0 && it.rival.isNotEmpty() && it.rival != it.word && !it.undo &&
            Triple(it.key.source, it.time, it.word) !in withdrawn
    }.sortedBy { it.time }
}

/** Time holdout is never used for gradient updates. Features are shared by every inference device. */
internal fun fitPersonal(
    receipts: List<Receipt>, previous: PersonalModel?, onProgress: (Int) -> Unit
): PersonalModel? {
    val started = System.nanoTime()
    val pairs = personalPairs(receipts)
    if (pairs.size < 20) return null
    val split = pairs.size - pairs.size / 5
    val holdout = pairs.drop(split)
    val weights = mutableMapOf<String, Double>()
    val model = PersonalModel(System.currentTimeMillis(), weights, split, holdout.size, 0.0, 0.0, 0)
    fun margin(m: PersonalModel?, r: Receipt) = if (m == null) 0.0 else
        m.score(r.word, r.context) - m.score(r.rival, r.context)
    fun loss(m: PersonalModel?) = holdout.map { ln1p(exp(-margin(m, it))) }.average()
    // Refit retained pairs from scratch so deletions and previous holdouts never leak into a new fit.
    for (i in 0 until split) {
        if (i % 32 == 0) onProgress(i * 100 / split)
        val r = pairs[i]
        val delta = 0.16 / (1.0 + exp(margin(model, r)))
        fun adjust(word: String, direction: Double) {
            fun change(key: String, rate: Double) {
                weights[key] = ((weights[key] ?: 0.0) * 0.999 + direction * rate).coerceIn(-1.0, 1.0)
            }
            change(word, if (r.context.isEmpty()) 1.0 else 0.25)
            if (r.context.isNotEmpty()) change(word + r.context, 1.0)
        }
        adjust(r.word, delta)
        adjust(r.rival, -delta)
    }
    if (weights.size > 18000) {
        val keep = weights.entries.sortedByDescending { kotlin.math.abs(it.value) }.take(18000).mapTo(hashSetOf()) { it.key }
        weights.keys.retainAll(keep)
    }
    onProgress(100)
    return model.copy(before=loss(previous), after=loss(model), millis=(System.nanoTime()-started)/1_000_000L)
}
