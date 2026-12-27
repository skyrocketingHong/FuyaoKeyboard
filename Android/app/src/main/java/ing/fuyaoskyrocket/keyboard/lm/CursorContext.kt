// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import java.text.BreakIterator
import java.util.Locale

internal class CursorText(val left: String, val right: String)

internal fun clipContext(text: String, limit: Int, tail: Boolean): String {
    if (text.isEmpty()) return ""
    val iterator = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) }
    var start = if (tail && text.length > limit) iterator.following(text.length-limit-1) else 0
    var end = if (!tail && text.length > limit) iterator.preceding(limit+1) else text.length
    if (start < end && text[start].isLowSurrogate()) start++
    if (end > start && text[end-1].isHighSurrogate()) end--
    return text.substring(start,end)
}

internal fun readCursor(connection: InputConnection, initial: EditorInfo?, position: Int, right: Boolean): CursorText? {
    if (position < 0) return null
    val after = if (right) 64 else 0
    val snapshot = initial?.takeIf { it.initialSelStart == position && it.initialSelEnd == position }
        ?.getInitialSurroundingText(128,after,0)
        ?: runCatching { connection.getSurroundingText(128,after,0) }.getOrNull()
    if (snapshot != null) {
        val at = snapshot.selectionStart
        val text = snapshot.text
        if (at !in 0..text.length || at != snapshot.selectionEnd ||
            snapshot.offset >= 0 && snapshot.offset + at != position) return null
        return CursorText(clipContext(text.subSequence(0,at).toString(),128,true),
            if (right) clipContext(text.subSequence(at,text.length).toString(),64,false) else "")
    }
    val left = connection.getTextBeforeCursor(128,0)?.toString() ?: return null
    val suffix = if (right) runCatching { connection.getTextAfterCursor(64,0)?.toString() }.getOrNull() else null
    return CursorText(clipContext(left,128,true),clipContext(suffix.orEmpty(),64,false))
}

/** Score identical right-side labels for no insertion and up to seven alternatives.
 * Segment boundaries must not allow a mixed token spanning the inserted and original text. */
internal fun CharacterModel.insertionGains(
    cursor: CursorText, choices: List<String>, checkActive: () -> Unit
): Map<String,Double> {
    val limit = length
    if (cursor.right.isBlank()) return emptyMap()
    val suffix = encode(clipContext(cursor.right,8,false))
    if (suffix.isEmpty() || 1 in suffix || suffix.size >= limit) return emptyMap()
    val inserts = (listOf("") + choices.distinct().take(7)).associateWith(::encode)
        .filterValues { 1 !in it && it.size + suffix.size <= limit }
    if (inserts.size < 2) return emptyMap()
    val span = inserts.values.maxOf { it.size } + suffix.size - 1
    val prefix = (intArrayOf(2) + encode(cursor.left)).takeLast(minOf(64,limit-span))
    val width = prefix.size + span
    val ids = LongArray(width * inserts.size)
    val targets = IntArray(ids.size)
    inserts.values.forEachIndexed { i, insert ->
        var offset = i * width
        for (id in prefix) ids[offset++] = id.toLong()
        for (id in insert) ids[offset++] = id.toLong()
        for (j in suffix.indices) {
            targets[offset-1] = suffix[j]
            if (j != suffix.lastIndex) ids[offset++] = suffix[j].toLong()
        }
    }
    checkActive()
    val scores = try {
        scoreRight(ids,inserts.size,targets)
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (_: Exception) {
        return emptyMap()
    }
    checkActive()
    if (scores.size != inserts.size || scores.any { !it.isFinite() }) return emptyMap()
    return inserts.keys.drop(1).mapIndexed { i, word -> word to (scores[i+1]-scores[0]).toDouble() }.toMap()
}

internal fun refinePredictions(words: List<String>, right: String, gains: Map<String,Double>): List<String> {
    if (gains.isEmpty()) return words
    return words.take(7).filter { word ->
        (gains[word] ?: Double.NEGATIVE_INFINITY) > 0.05 && !right.startsWith(word) &&
            !word.endsWith(right.take(2)) && word !in listOf("。","！","？")
    }.sortedByDescending { gains.getValue(it).coerceIn(-2.0,2.0) - 0.18 * words.indexOf(it) }
}
