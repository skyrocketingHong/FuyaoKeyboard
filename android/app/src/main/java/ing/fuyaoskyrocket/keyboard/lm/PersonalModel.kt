// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import java.security.MessageDigest
import kotlin.math.exp
import kotlin.math.ln1p
import kotlin.math.sqrt

@Serializable internal data class PersonalModel(
    val version: Long, val weights: Map<String, Double>, val samples: Int, val validation: Int,
    val before: Double, val after: Double, val millis: Long, val format: Int = 1,
    @Transient val network: PersonalNetwork? = null,
    @Transient val preservesChoices: Boolean = true,
    val features: Int = 1, val evidenceHash: String = "",
    val baseHash: String = "", val vocabularyHash: String = "",
    val correctBefore: Int? = null, val correctAfter: Int? = null
) {
    fun score(word: String, context: String, key: String = "") = ((weights[word] ?: 0.0) +
        (if (features == 2 && key.isNotEmpty()) weights["k" + word + key] ?: 0.0 else 0.0) +
        (network?.score(word, context, key) ?: 0.0) +
        (if (context.isEmpty()) 0.0 else weights[word + context] ?: 0.0)).coerceIn(-1.5,1.5)
    val passed get() = preservesChoices && validation >= 4 && after.isFinite() && after < minOf(before, ln1p(1.0)) - 1e-6
}

internal const val MIN_PAIRS = 8
internal fun validationPairs(count: Int) = maxOf(4, count / 5)
internal const val AUTO_INTERVAL = 21_600_000L
internal fun Receipt.comparison() = language == "pinyin" && !undo && position > 0 && rival.isNotEmpty() && rival != word

internal fun trainingDelay(last: Long, now: Long): Long {
    val elapsed = now - last
    return if (last > 0 && elapsed in 0L until AUTO_INTERVAL) AUTO_INTERVAL - elapsed else 0L
}

internal fun personalPairs(receipts: List<Receipt>): List<Receipt> =
    effectiveReceipts(receipts).filter(Receipt::comparison).distinctBy { it.key }
        .sortedWith(compareBy({ it.time }, { it.key }))

/** A burst of a single word cannot qualify a model or be its only test. */
internal fun hasTrainingCoverage(pairs: List<Receipt>): Boolean {
    if (pairs.size < MIN_PAIRS) return false
    val split = pairs.size - validationPairs(pairs.size)
    val train = pairs.subList(0, split)
    val test = pairs.subList(split, pairs.size)
    return train.any { it.word != train.first().word } && test.any { it.word != test.first().word } &&
        pairs.groupingBy { it.word }.eachCount().values.sumOf { minOf(it, 4) } >= MIN_PAIRS
}

internal fun effectiveReceipts(receipts: List<Receipt>): List<Receipt> {
    val exact = receipts.mapNotNullTo(hashSetOf()) { if (it.undo) it.undoOf else null }
    val withdrawn = receipts.filter { it.undo && it.undoOf == null }.mapTo(hashSetOf()) { Triple(it.key.source, it.time, it.word) }
    return receipts.filter {
        !it.undo && !it.derived && it.retained == null && it.key !in exact &&
            Triple(it.key.source, it.time, it.word) !in withdrawn
    }
}

// Hash exactly the ordered examples used in the fit. Arrival order is not a training feature.
internal fun evidenceHash(pairs: List<Receipt>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    for (r in pairs) {
        digest.update("${r.key.source}/${r.key.number}/${r.time}/${r.word}/${r.rival}/${r.context}/${r.code}\n".encodeToByteArray())
    }
    return digest.digest().toHexString()
}

internal fun PersonalModel.hasEvidence(pairs: List<Receipt>): Boolean {
    val n = samples + validation
    return n in 1..pairs.size && evidenceHash.isNotEmpty() &&
        evidenceHash == evidenceHash(pairs.take(n))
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
    if (!hasTrainingCoverage(pairs)) return null
    val split = pairs.size - validationPairs(pairs.size)
    val holdout = pairs.drop(split)
    val weights = mutableMapOf<String, Double>()
    val model = PersonalModel(maxOf(System.currentTimeMillis(), (previous?.version ?: 0L) + 1), weights,
        split, holdout.size, 0.0, 0.0, 0, features = 2, evidenceHash = evidenceHash(pairs))
    fun margin(m: PersonalModel?, r: Receipt) = m?.margin(r) ?: 0.0
    fun loss(m: PersonalModel?) = holdout.map { ln1p(exp(-margin(m, it))) }.average()
    // Refit retained pairs from scratch so deletions and previous holdouts never leak into a new fit.
    val occurrences = mutableMapOf<String, Int>()
    val limit = minOf(1.0, split / 12.0)
    for (i in 0 until split) {
        if (i % 32 == 0) onProgress(i * 80 / split)
        val r = pairs[i]
        val count = (occurrences[r.word] ?: 0) + 1
        occurrences[r.word] = count
        val delta = 0.16 * minOf(1.0, sqrt(4.0 / count)) / (1.0 + exp(margin(model, r)))
        fun adjust(word: String, direction: Double) {
            fun change(key: String, rate: Double) {
                weights[key] = ((weights[key] ?: 0.0) * 0.999 + direction * rate).coerceIn(-limit, limit)
            }
            change(word, if (r.context.isEmpty()) 1.0 else 0.25)
            if (r.context.isNotEmpty()) change(word + r.context, 1.0)
            // For small histories learn an exact spelling bias before a network is available.
            if (pairs.size < 500 && r.code.isNotEmpty()) change("k" + word + r.code, 0.65)
        }
        adjust(r.word, delta)
        adjust(r.rival, -delta)
    }
    if (weights.size > 18000) {
        val keep = weights.entries.sortedByDescending { kotlin.math.abs(it.value) }.take(18000).mapTo(hashSetOf()) { it.key }
        weights.keys.retainAll(keep)
    }
    fun correct(candidate: PersonalModel) = holdout.count { margin(candidate, it) > 0.0 }
    // A missed deep alternative costs more taps than a missed second choice. This is
    // a position-weighted pair metric, not a reconstruction of the whole Rime list.
    fun missedCost(candidate: PersonalModel?) = holdout.sumOf {
        if (margin(candidate,it) > 0.0) 0.0 else ln1p(it.position.toDouble())
    }
    val before = loss(previous)
    var best = model.copy(before = before, after = loss(model))
    if (pairs.size >= 500) {
        val network = PersonalNetwork.fit(pairs.take(split), model) { onProgress(85) }
        val combined = model.copy(format = 2, network = network)
        val after = loss(combined)
        if (after < best.after - 1e-6 && correct(combined) >= correct(model) && missedCost(combined) <= missedCost(model)) {
            best = combined.copy(before = before, after = after)
        }
    }
    // Check the older and newer portions separately: a surge in one topic must not
    // conceal a regression on the other. Neither portion is used to fit the model.
    val stableWindows = listOf(holdout.take(holdout.size / 2), holdout.drop(holdout.size / 2)).all { window ->
        window.count { best.margin(it) > 0 } >= window.count { margin(previous, it) > 0 } &&
            window.sumOf { ln1p(exp(-best.margin(it))) } <= window.sumOf { ln1p(exp(-margin(previous, it))) } + 1e-9
    }
    // Confirmed first choices are guards, never synthetic negative examples. Only
    // compare repeated choices with the same spelling and allowed context.
    val stableFirst = effectiveReceipts(receipts).asSequence()
        .filter { it.language == "pinyin" && it.position == 1 && it.rival.isEmpty() && it.code.isNotEmpty() && it.prediction != true }
        .groupingBy { Triple(it.word, it.context, it.code) }.eachCount()
        .all { (key, count) ->
            val (word, context, code) = key
            count < 3 || best.score(word, context, code) >=
                minOf(0.0, previous?.score(word, context, code) ?: 0.0) - 1.0 / 3
        }
    onProgress(100)
    return best.copy(
        correctBefore = previous?.let(::correct) ?: 0, correctAfter = correct(best),
        preservesChoices = stableFirst && stableWindows && (previous == null ||
            correct(best) >= correct(previous) && missedCost(best) <= missedCost(previous)),
        millis = (System.nanoTime() - started) / 1_000_000L
    )
}
