// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.core

import ing.fuyaoskyrocket.keyboard.lm.LocalOrder
import ing.fuyaoskyrocket.keyboard.lm.LocalWord
import ing.fuyaoskyrocket.keyboard.rime.RimeFrame

/** A manual conversion can consume only the composition from which it was opened. */
class ConversionInput internal constructor(internal val revision: Long, val text: String)

internal val CandidateWord.isLuaConversion get() = comment == "〔转换〕"

internal fun RimeFrame.conversionSource(): String? =
    candidates.firstOrNull()?.text?.takeIf {
        wholeCandidate && !ascii && !hasPrevious && highlighted == 0 &&
            preedit.isNotEmpty() && it.length in 1..192
    }

/** Prefer an exact Chinese phrase. Raw spellings have meaning only in verified input modes. */
internal inline fun RimeFrame.conversionResults(
    enabled: Boolean, raw: () -> String?, fullPinyin: () -> Boolean,
    nineKey: Boolean = schemaId == "t9",
    convert: (String, Boolean) -> List<String>
): List<String> {
    val source = conversionSource() ?: return emptyList()
    // A second timestamp or UUID would not be removed by text deduplication.
    if (!enabled || candidates.any { it.isLuaConversion }) return emptyList()
    val direct = convert(source, false)
    if (direct.isNotEmpty()) return direct
    if (!nineKey && (preedit.length !in 5..128 ||
            !preedit.all { it in 'a'..'z' || it == ' ' || it == '\'' } || !fullPinyin())) return emptyList()
    val code = raw()?.takeIf { it.length in 5..96 } ?: return emptyList()
    if (nineKey && code.any { it !in '2'..'9' }) return emptyList()
    if (!nineKey && code.any { it !in 'a'..'z' && it != '\'' }) return emptyList()
    return convert(code, true)
}

/** Merge only the visible prefix. The untouched tail is paged by its real Rime index. */
internal fun RimeFrame.withConversions(ranked: LocalOrder?, results: List<String>): LocalOrder? {
    if (results.isEmpty() || ranked?.predictions == true) return ranked
    val base = ranked?.items ?: candidates.mapIndexed { index, word -> LocalWord(word, index) }
    if (base.isEmpty()) return ranked
    val seen = base.mapTo(mutableSetOf()) { it.word.text }
    val extras = results.asSequence().filter { it.isNotBlank() && seen.add(it) }.take(8).map {
        LocalWord(CandidateWord("", it, ""), engineIndex = null, requiresTap = true, conversion = true)
    }.toList()
    if (extras.isEmpty()) return ranked
    val source = candidates.first().text
    val shortNumber = source.length <= 2 && source.all { it in "零〇一二两兩三四五六七八九十百千万萬亿億" }
    val insertion = if (shortNumber) minOf(3, base.size) else 1
    return LocalOrder(base.toMutableList().apply { addAll(insertion, extras) },
        candidates.size, usesModel = ranked != null)
}
