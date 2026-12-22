// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.math.exp
import kotlin.math.ln1p

@Serializable internal data class PersonalModel(
    val version: Long, val weights: Map<String, Double>, val samples: Int, val validation: Int,
    val before: Double, val after: Double, val millis: Long, val format: Int = 1,
    @Transient val network: PersonalNetwork? = null,
    @Transient val preservesChoices: Boolean = true
) {
    fun score(word: String, context: String, key: String = "") = ((weights[word] ?: 0.0) +
        (network?.score(word, context, key) ?: 0.0) +
        (if (context.isEmpty()) 0.0 else weights[word + context] ?: 0.0)).coerceIn(-1.5,1.5)
    val passed get() = preservesChoices && validation >= 4 && after.isFinite() && after < minOf(before, ln1p(1.0)) - 1e-6
}

internal fun personalPairs(receipts: List<Receipt>): List<Receipt> {
    val withdrawn = receipts.filter { it.undo }.mapTo(hashSetOf()) { Triple(it.key.source, it.time, it.word) }
    return receipts.filter {
        it.position > 0 && it.rival.isNotEmpty() && it.rival != it.word && !it.undo &&
            Triple(it.key.source, it.time, it.word) !in withdrawn
    }.sortedBy { it.time }
}

private fun PersonalModel.margin(r: Receipt) =
    score(r.word, r.context, r.code) - score(r.rival, r.context, r.code)

// Require two consecutive windows of new, confirmed choices. A single change
// of topic must not roll the user back to an older version.
internal fun preferPrevious(receipts: List<Receipt>, versions: List<PersonalModel>): Boolean {
    if (versions.size < 2) return false
    val active = versions[0]
    val prior = versions[1]
    val fresh = personalPairs(receipts).filter { it.time > active.version }.takeLast(100)
    return fresh.size == 100 && fresh.chunked(50).all { window ->
        window.count { prior.margin(it) > 0 } > window.count { active.margin(it) > 0 } &&
            window.sumOf { ln1p(exp(-prior.margin(it))) } < window.sumOf { ln1p(exp(-active.margin(it))) }
    }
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
    fun margin(m: PersonalModel?, r: Receipt) = m?.margin(r) ?: 0.0
    fun loss(m: PersonalModel?) = holdout.map { ln1p(exp(-margin(m, it))) }.average()
    // Refit retained pairs from scratch so deletions and previous holdouts never leak into a new fit.
    for (i in 0 until split) {
        if (i % 32 == 0) onProgress(i * 80 / split)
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
    fun correct(candidate: PersonalModel) = holdout.count { margin(candidate, it) > 0.0 }
    val before = loss(previous)
    var best = model.copy(before = before, after = loss(model))
    if (pairs.size >= 500) {
        val network = PersonalNetwork.fit(pairs.take(split), model) { onProgress(85) }
        val combined = model.copy(format = 2, network = network)
        val after = loss(combined)
        if (after < best.after - 1e-6 && correct(combined) >= correct(model)) {
            best = combined.copy(before = before, after = after)
        }
    }
    onProgress(100)
    return best.copy(
        preservesChoices = previous == null || correct(best) >= correct(previous),
        millis = (System.nanoTime() - started) / 1_000_000L
    )
}
