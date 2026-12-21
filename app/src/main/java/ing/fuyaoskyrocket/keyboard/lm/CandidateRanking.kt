// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import kotlin.math.ln1p

/** Scores are mean token log probabilities. There is no Rime probability in the JNI menu. */
internal fun rankCandidates(
    base: Array<CandidateWord>,
    context: String,
    scores: Map<String, Float>,
    frequencies: Map<String, Int>,
    paths: List<String>,
    corrections: List<LocalWord>,
    canPromote: Boolean,
    ambiguous: Boolean = false,
    bonus: (String) -> Double
): LocalOrder? {
    val native = base.mapIndexed { index, word -> LocalWord(word, index) }.toMutableList()
    val first = base.firstOrNull()?.text.orEmpty()
    val hasContext = context.any { it in '㐀'..'鿿' || it.isLetterOrDigit() }
    val seen = base.mapTo(mutableSetOf()) { it.text }
    val personal = (seen + paths).associateWith(bonus)
    val firstScore = scores[first]
    val occurrences = base.groupingBy { it.text }.eachCount()
    val slots = base.indices.filter { index ->
        val text = base[index].text
        text.length == first.length && occurrences[text] == 1 && text.any { it in '㐀'..'鿿' } &&
            base[index].comment.isBlank() && (text in scores || personal.getValue(text) > 0)
    }
    fun evidence(text: String): Double {
        val frequency = frequencies[text]
        val complete = when {
            frequency == null -> 0.0
            frequency < 100 -> -0.65
            else -> 0.06 * ln1p(frequency.toDouble()).coerceAtMost(14.0)
        }
        val lm = if (hasContext && firstScore != null && first.length > 1) {
            val delta = (scores[text] ?: firstScore) - firstScore
            0.46 * delta.coerceIn(-3f, 3f)
        } else 0.0
        return lm + personal.getValue(text) + complete
    }

    if (slots.size > 1 && (hasContext || personal.values.any { it != 0.0 })) {
        val score = slots.associateWith { evidence(base[it].text) - 0.36 * ln1p(it.toDouble()) }
        val ranking = slots.sortedByDescending(score::getValue).toMutableList()
        val best = ranking.first()
        if (best != 0 && 0 in slots) {
            val alternative = base[best].text
            val preferred = personal.getValue(alternative) - personal.getValue(first)
            val clear = hasContext && first.length > 1 && firstScore != null &&
                (scores[alternative] ?: firstScore) - firstScore > 1.5f &&
                (frequencies[alternative] ?: 0) >= 1000
            val promote = canPromote && (preferred >= 0.65 || clear) &&
                score.getValue(best) - score.getValue(0) > 0.35
            if (!promote) {
                ranking.remove(0)
                ranking.add(0, 0)
            }
        }
        val sorted = ranking.map(native::get)
        slots.forEachIndexed { i, slot -> native[slot] = sorted[i] }
    }

    // An additional sentence must match the entire code. It has no Rime index
    // and cannot silently replace the user's first candidate.
    val alternatives = paths.filter {
        it in scores && ((frequencies[it] ?: 100) >= 100 || personal.getValue(it) > 0) && seen.add(it)
    }
        .sortedByDescending { scores.getValue(it) + personal.getValue(it) }.take(2)
    var position = minOf(3, native.size)
    for (text in alternatives) native.add(position++, LocalWord(CandidateWord("", text, ""), null))
    val edits = corrections.filter { seen.add(it.word.text) }
    if (ambiguous) {
        if (native.size >= 5) native.addAll(5, edits.take(1))
    } else {
        native.addAll(minOf(1, native.size), edits.take(3))
        // Further alternatives are reachable by scrolling or expanding the same indexed menu.
        if (native.size >= 8) native.addAll(edits.drop(3))
    }
    if (native.indices.all { native[it].engineIndex == it }) return null
    return LocalOrder(native.mapIndexed { index, item ->
        item.copy(word = item.word.copy(label = base.getOrNull(index)?.label.orEmpty()))
    }, base.size)
}
