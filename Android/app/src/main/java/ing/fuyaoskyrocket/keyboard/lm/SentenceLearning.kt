// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import java.text.BreakIterator
import java.util.Locale

/** Only confirmed IME selections enter this bounded, editor-local buffer. A readback
 * is a comparison, never a source of text. Unknown edits sever the chain. */
internal class SelectedSpan(val start: Int, val text: String, val feedback: LearnFeedback) {
    val end get() = start + text.length
    val code get() = feedback.code.takeIf { !feedback.prediction && feedback.correction == null }.orEmpty()
    var combined = false
}

internal class EditTrail {
    private val spans = ArrayDeque<SelectedSpan>()
    private var verified = false
    val end get() = spans.lastOrNull()?.end
    fun clear() {
        spans.clear()
        verified = false
    }

    fun append(start: Int, text: String, choice: LearnFeedback) {
        if (start < 0 || choice.eventId.isEmpty() || choice.position <= 0 ||
            !acceptableCommit(text,choice.technical)) return clear()
        val last = spans.lastOrNull()
        if (last != null && (last.end != start || last.feedback.schema != choice.schema ||
                last.feedback.dictionary != choice.dictionary)) clear()
        spans.addLast(SelectedSpan(start,text,choice))
        while (spans.size > 8 || spans.last().end - spans.first().start > 128) spans.removeFirst()
        verified = false
    }

    fun verify(cursor: Int, left: String?): Boolean {
        verified = spans.isNotEmpty() && end == cursor && left != null &&
            left.endsWith(spans.joinToString("") { it.text })
        return verified
    }

    fun edited(start: Int) {
        if (start < 0) return clear()
        while (spans.isNotEmpty() && spans.last().end > start) spans.removeLast()
        // A second backspace may reach the previous word. Until then neither verify nor
        // append can cross this gap: both require the exact endpoint.
        verified = false
    }

    fun snapshot(cursor: Int): List<SelectedSpan> =
        if (verified && cursor == end) spans.toList() else emptyList()
}

internal class Compound(val word: String, val code: String, val owner: SelectedSpan)

/** Emit only words with real dictionary boundaries or adjacent explicit choices.
 * Do not store a sentence containing punctuation as a standalone term. */
internal fun compounds(spans: List<SelectedSpan>, dictionary: PinyinLexicon?): List<Compound> {
    val result = linkedMapOf<String,Compound>()
    for ((index,span) in spans.withIndex()) {
        if (span.combined) continue
        if (span.text.length > 16 || span.text.any { it in "，。！？；" }) {
            val words = BreakIterator.getWordInstance(Locale.CHINESE).apply { setText(span.text) }
            var start = words.first()
            while (start < span.text.length && result.size < 16) {
                val boundary = words.following(start)
                if (boundary == BreakIterator.DONE) break
                val known = (minOf(start+6,span.text.length) downTo start+2).firstOrNull { end ->
                    val part = span.text.substring(start,end)
                    isPhrase(part) && dictionary?.reading(part,"") != null
                }
                val end = known ?: boundary
                val part = span.text.substring(start,end)
                if (isPhrase(part) && part.length <= 12 && part != span.text) result[part] = Compound(part,"",span)
                start = end
            }
        }
        if (!isPhrase(span.text)) continue
        var word = span.text
        var code = span.code
        for (j in index-1 downTo maxOf(0,index-7)) {
            val prior = spans[j]
            if (prior.end != spans[j+1].start || !isPhrase(prior.text) || word.length + prior.text.length > 32) break
            word = prior.text + word
            code = if (code.isEmpty() || prior.code.isEmpty()) "" else prior.code + code
            if (word.length <= 16 && word !in result && result.size < 16)
                result[word] = Compound(word,code,span)
        }
    }
    return result.values.take(16)
}

internal fun submitOnce(eligible: Boolean, send: () -> Boolean, reinforce: () -> Unit) {
    if (send() && eligible) reinforce()
}
