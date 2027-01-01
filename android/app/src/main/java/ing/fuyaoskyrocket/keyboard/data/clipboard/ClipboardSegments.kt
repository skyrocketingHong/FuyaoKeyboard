// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data.clipboard

import androidx.core.util.PatternsCompat
import java.text.BreakIterator
import java.util.BitSet
import java.util.Locale

internal enum class PartKind { Link, Email, Number, Noun, Word, Other }

internal data class ClipboardPart(val start: Int, val text: String, val kind: PartKind) {
    val end get() = start + text.length
}

// Bound address matching at prose punctuation. AndroidX WEB_URL alone accepts Chinese commas
// and the rest of the sentence as URL path characters.
private val address = Regex(
    """(?i)(?:https?://|ftp://|www\.)[^\s\p{Z}<>“”‘’"《》。，！？、；：（）【】]++""" +
        """|(?<![a-z0-9._%+\-])[a-z0-9._%+\-]{1,256}@[a-z0-9.\-]{1,255}""" +
        """|(?<![a-z0-9._@\-])(?:[a-z0-9\-]{1,63}\.(?=[a-z0-9]))++[a-z]{2,63}(?![a-z0-9])(?::\d{1,5})?(?:[/?#][^\s\p{Z}<>“”‘’"《》。，！？、；：（）【】]*+)?"""
)
private val numbers = Regex("""\p{Nd}++(?!\uFE0F?\u20E3)""")

/** Android implements java.text.BreakIterator with ICU, including dictionary-based CJK segmentation. */
internal fun splitClipboard(
    text: String, sensitive: Boolean, nouns: Lazy<ClipboardNouns> = clipboardNouns
): List<ClipboardPart> {
    if (sensitive || text.isBlank()) return emptyList()
    val words = BreakIterator.getWordInstance(Locale.CHINESE).apply { setText(text) }
    val parts = ArrayList<ClipboardPart>()
    var cursor = 0
    fun emit(end: Int, kind: PartKind) {
        val value = text.substring(cursor, end)
        if (value.isNotBlank()) parts.add(ClipboardPart(cursor, value, kind))
        cursor = end
    }
    fun nounAt(index: Int, end: Int) =
        if (text[index] in '\u3400'..'\u9fff') nouns.value.longest(text, index, end) else 0

    var boundary = words.first()
    fun plain(end: Int) {
        while (cursor < end) {
            val length = nounAt(cursor, end)
            if (length > 0) {
                emit(cursor + length, PartKind.Noun)
                continue
            }
            while (boundary != BreakIterator.DONE && boundary <= cursor) boundary = words.next()
            var stop = if (boundary == BreakIterator.DONE) end else minOf(boundary, end)
            // A dictionary noun can start inside a longer ICU run.
            for (i in cursor + 1 until stop) {
                if (nounAt(i, end) > 0) {
                    stop = i
                    break
                }
            }
            val kind = if (Character.isLetterOrDigit(text.codePointAt(cursor))) PartKind.Word else PartKind.Other
            emit(stop, kind)
        }
    }
    fun beforeAddress(end: Int) {
        val digits = numbers.toPattern().matcher(text).region(cursor, end)
        while (digits.find()) {
            plain(digits.start())
            emit(digits.end(), PartKind.Number)
        }
        plain(end)
    }
    if ('.' in text || "://" in text) {
        for (match in address.findAll(text)) {
            var value = match.value.trimEnd('.', ',', '!', '?', ';', ':', '\'', ']', '}')
            if (value.endsWith(')') && value.count { it == ')' } > value.count { it == '(' }) value = value.dropLast(1)
            val kind = when {
                value.contains("://") || value.startsWith("www.", ignoreCase = true) -> PartKind.Link
                PatternsCompat.EMAIL_ADDRESS.matcher(value).matches() -> PartKind.Email
                PatternsCompat.WEB_URL.matcher(value).matches() -> PartKind.Link
                else -> continue
            }
            beforeAddress(match.range.first)
            emit(match.range.first + value.length, kind)
        }
    }
    beforeAddress(text.length)
    return parts
}

/** Address digits are never separate suggestions. Preserve leading zeroes and first occurrence. */
internal fun quickParts(parts: List<ClipboardPart>): List<ClipboardPart> {
    if (parts.size <= 1) return emptyList()
    return sequenceOf(
        parts.asSequence().filter { it.kind == PartKind.Link || it.kind == PartKind.Email || it.kind == PartKind.Number },
        parts.asSequence().filter { it.kind == PartKind.Noun },
        parts.asSequence().filter { it.kind == PartKind.Word && it.text.length > 1 },
        parts.asSequence().filter { it.kind == PartKind.Word && it.text.length == 1 }
    ).flatten().distinctBy { it.text }.take(6).toList()
}

/** Selection is positional. Neighbouring pieces retain the original whitespace between them. */
internal fun selectedText(source: String, parts: List<ClipboardPart>, selected: BitSet): String {
    if (selected.isEmpty()) return ""
    if (selected.cardinality() == parts.size) return source
    return buildString {
        var previous = -2
        var index = selected.nextSetBit(0)
        while (index >= 0) {
            val part = parts[index]
            if (index == previous + 1) append(source, parts[previous].end, part.start)
            append(part.text)
            previous = index
            index = selected.nextSetBit(index + 1)
        }
    }
}
