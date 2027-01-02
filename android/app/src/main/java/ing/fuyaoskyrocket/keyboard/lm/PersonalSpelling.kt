// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.nativeime.NativeWord
import ing.fuyaoskyrocket.keyboard.nativeime.PersonalEdge

/** Recheck actual syllables after matching a compact alias. In particular xi'an is not xian.
 * Opaque legacy codes can still be recalled as whole terms but have no reliable internal spans. */
internal fun WordDetail.sentenceEdges(
    hit: Recall, method: String, prefix: String, starts: List<Int>
): List<PersonalEdge> = buildList {
    val saved = if (preserved || hit.pinned) readings else emptyList()
    val imported = rime?.takeIf { it.enabled }?.readings.orEmpty()
    for (reading in (saved + imported).distinct()) {
        val sounds = reading.split(' ', '\'').filter(String::isNotEmpty)
        if (sounds.isEmpty() || sounds.any { unit -> unit.any { it !in 'a'..'z' } }) continue
        if (method == "flypy" && sounds.size != hit.text.length) continue
        var offset = prefix.length
        val boundaries = ArrayList<Int>(sounds.size)
        for (sound in sounds.asReversed()) {
            val keys = when (method) {
                "pinyin" -> sound
                "flypy" -> SpellingAdapter.flyKey(sound) ?: break
                "t9" -> SpellingAdapter.digits(sound)
                else -> return@buildList
            }
            if (boundaries.isNotEmpty() && offset > 0 && prefix[offset - 1] == '\'') offset--
            offset -= keys.length
            if (offset < 0 || !prefix.startsWith(keys, offset)) break
            boundaries.add(offset)
        }
        if (boundaries.size != sounds.size || offset !in starts) continue
        val weight = when {
            hit.pinned -> 13_000
            manual && reading in saved -> 11_000
            else -> 6_000 + (32 - hit.count.countLeadingZeroBits()).coerceAtMost(12) * 350
        }
        add(PersonalEdge(offset, NativeWord(hit.text, prefix.length, reading = sounds.joinToString(" "),
            boundaries = if (method == "pinyin") boundaries.reversed() else emptyList()), weight))
    }
}

internal fun WordDetail.alignedRecall(hit: Recall, method: String, raw: String): Recall? {
    val typed = raw.removeSuffix("'")
    val match = sentenceEdges(hit, method, typed, listOf(0)).maxByOrNull { it.weight }
    if (match != null) return hit.copy(nativeWord = match.word.copy(consumed = raw.length))
    // An explicitly typed boundary rules out a different stored syllabification.
    return hit.takeUnless { '\'' in typed && allReadings.isNotEmpty() }
}
