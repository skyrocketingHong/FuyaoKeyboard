// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import kotlin.math.ln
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
    decision: JointDecision? = null,
    personalPaths: Set<String> = emptySet(),
    established: Set<String> = emptySet(),
    bonus: (String) -> Double
): LocalOrder? {
    val native = base.mapIndexed { index, word -> LocalWord(word, index) }.toMutableList()
    val first = base.firstOrNull()?.text.orEmpty()
    val hasContext = context.any { it in '㐀'..'鿿' || it.isLetterOrDigit() }
    val seen = base.mapTo(mutableSetOf()) { it.text }
    val personal = (seen + paths).associateWith(bonus)
    val firstScore = scores[first]
    val occurrences = base.groupingBy { it.text }.eachCount()
    fun confident(text: String): Boolean {
        if ((frequencies[text] ?: 100) >= 100) return true
        // A rare but well-supported proper name can be a better continuation than a common homophone.
        val score = scores[text] ?: return false
        return context.length >= 2 && firstScore != null && score >= -3f && score - firstScore > 5f
    }
    val slots = base.indices.filter { index ->
        val text = base[index].text
        (text.length == first.length || text in paths || text in frequencies) &&
            occurrences[text] == 1 && text.any { it in '㐀'..'鿿' } && base[index].comment.isBlank() &&
            (index == 0 || confident(text) || personal.getValue(text) > 0) &&
            (text in scores || personal.getValue(text) > 0)
    }

    // Compare complete paths and native menu entries on the same mean log-probability scale.
    // Reserve the first slot unless the challenger also clears an absolute confidence floor.
    fun evidence(text: String, index: Int?): Double {
        val frequency = frequencies[text]
        val lexical = when {
            frequency == null -> 0.0
            frequency < 100 -> -0.65
            else -> 0.03 * ln(frequency / 1000.0).coerceIn(-6.0, 6.0)
        }
        val prior = if (index == null) 0.3 else 0.35 * ln1p(index.toDouble())
        val match = if (text in paths || frequency != null) 0.4 else 0.0
        val lengthPenalty = if (text.length == first.length) 0.0 else 0.5
        val lm = if (hasContext && firstScore != null)
            ((scores[text] ?: firstScore) - firstScore).coerceIn(-10f, 10f).toDouble() else 0.0
        val adjustment = if (hasContext) decision?.adjustment(text, first) ?: 0.0 else 0.0
        if (decision?.unified == true && hasContext && firstScore != null) {
            return ((scores[text] ?: firstScore) - firstScore).toDouble() + adjustment + personal.getValue(text)
        }
        return lm + adjustment + personal.getValue(text) + lexical + match - prior - lengthPenalty
    }
    val alternatives = paths.filter {
        it in scores && (confident(it) || personal.getValue(it) > 0) && seen.add(it)
    }.sortedByDescending { if (hasContext) evidence(it, null) else scores.getValue(it) + personal.getValue(it) }.take(if (decision == null) 2 else 3)
    val nativeScores = slots.associateWith { evidence(base[it].text, it) }
    val ranking = if (hasContext || personal.values.any { it != 0.0 })
        slots.sortedByDescending(nativeScores::getValue).toMutableList() else slots.toMutableList()
    val challenger = ranking.firstOrNull()
    val generated = alternatives.firstOrNull()
    val best = if (generated != null && challenger != null &&
        evidence(generated, null) > nativeScores.getValue(challenger)) generated
        else challenger?.let { base[it].text }
    val promote = if (best == null || best == first || 0 !in slots || !canPromote) false else {
        val learned = personal.getValue(best) - personal.getValue(first)
        val margin = evidence(best, if (best == generated) null else challenger) - nativeScores.getValue(0)
        val protectLexicalMatch = first in frequencies && best !in frequencies
        val contextual = hasContext && firstScore != null && (scores[best] ?: Float.NEGATIVE_INFINITY) >= -6.8f &&
            (first.length > 1 || context.length >= 2)
        val threshold = if (protectLexicalMatch && learned < 0.65) 0.95 else 0.6
        val supported = contextual && (decision == null || decision.accepts(best, first))
        (best !in personalPaths || best in established || personal.getValue(best) >= 20.0) &&
            (best != generated || learned >= 0) && (learned >= 0.65 || supported) && margin > threshold
    }
    if (0 in slots && (!promote || best == generated)) {
        ranking.remove(0)
        ranking.add(0, 0)
    }
    val sorted = ranking.map(native::get)
    slots.forEachIndexed { i, slot -> native[slot] = sorted[i] }
    val usefulPath = hasContext && generated != null && (scores[generated] ?: -12f) >= -6f
    var position = minOf(if (usefulPath) 2 else 3, native.size)
    for (text in alternatives) {
        native.add(if (promote && text == best) 0 else position, LocalWord(CandidateWord("", text, ""), null,
            personal = text in personalPaths, requiresTap = text in personalPaths && !(promote && text == best && text in established) && personal.getValue(text) < 20.0))
        position++
    }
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
