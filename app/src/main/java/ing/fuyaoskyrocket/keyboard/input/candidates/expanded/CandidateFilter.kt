// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.candidates.expanded

import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import java.io.InputStream

internal enum class CandidateFilter(val label: Int) {
    All(R.string.filter_all), Han(R.string.filter_han), Radical(R.string.filter_radical),
    Strokes(R.string.filter_strokes), Emoji(R.string.picker_emoji);

    val grouped get() = this == Radical || this == Strokes
}

internal const val STROKES = "一丨丿丶┐"

internal data class HanInfo(val radical: Char, val order: String) {
    val count get() = order.length
    val component get() = when (radical) {
        '人' -> if (order.startsWith("丿丨")) '亻' else radical
        '言' -> if (order.startsWith("丶┐")) '讠' else radical
        '阜', '邑' -> if (order.startsWith("┐丨") || order.endsWith("┐丨")) '阝' else radical
        '水' -> if (order.startsWith("丶丶一")) '氵' else radical
        '手' -> if (order.startsWith("一丨一")) '扌' else radical
        '艸' -> if (order.startsWith("一丨丨")) '艹' else radical
        else -> radical
    }
}

internal class HanIndex(input: InputStream) {
    // Big-endian radical, count and two four-bit strokes per byte. Decode once off the input path.
    private val records = input.buffered().use { stream ->
        val bytes = java.io.DataInputStream(stream)
        Array(0xa000 - 0x4e00) {
            val radical = bytes.readChar()
            val count = bytes.readUnsignedByte()
            require(count in 1..64 && radical.code in 0x4e00..0x9fff)
            val order = buildString(count) {
                repeat((count + 1) / 2) {
                    val pair = bytes.readUnsignedByte()
                    append(STROKES[pair shr 4])
                    if (length < count) append(STROKES[pair and 15])
                }
            }
            HanInfo(radical, order)
        }.also { require(bytes.read() == -1) }
    }

    operator fun get(point: Int) = records.getOrNull(point - 0x4e00)
}

internal typealias IndexedWord = IndexedValue<CandidateWord>
internal data class CandidateGroup(val heading: String?, val words: List<IndexedWord>)

internal fun containsEmoji(text: String): Boolean {
    var pos = 0
    while (pos < text.length) {
        val cp = text.codePointAt(pos)
        // Digits, # and * count only when they actually form a keycap.
        if (cp == 0x20e3 || cp > 127 && Character.isEmoji(cp)) return true
        pos += Character.charCount(cp)
    }
    return false
}

internal fun filterCandidates(
    words: List<IndexedWord>, mode: CandidateFilter, prefix: String, index: HanIndex?
): List<CandidateGroup> {
    val matches = words.filter { (_, word) ->
        val text = word.text
        if (mode == CandidateFilter.Emoji) return@filter containsEmoji(text)
        if (text.isEmpty()) return@filter false
        val first = text.codePointAt(0)
        if (mode != CandidateFilter.All &&
            (text.length != Character.charCount(first) || !Character.isIdeographic(first) || Character.UnicodeScript.of(first) != Character.UnicodeScript.HAN)) return@filter false
        prefix.isEmpty() || index?.get(first)?.order?.startsWith(prefix) == true
    }
    if (!mode.grouped) return listOf(CandidateGroup(null, matches))
    val groups = matches.groupBy { (_, word) ->
        val info = index?.get(word.text.codePointAt(0))
        when {
            info == null -> "?"
            mode == CandidateFilter.Radical -> info.component.toString()
            else -> info.count.toString()
        }
    }.map { CandidateGroup(it.key, it.value) }
    return if (mode == CandidateFilter.Radical) {
        groups.sortedByDescending { if (it.heading == "?") 0 else it.words.size }
    } else groups.sortedBy { it.heading?.toIntOrNull() ?: Int.MAX_VALUE }
}
