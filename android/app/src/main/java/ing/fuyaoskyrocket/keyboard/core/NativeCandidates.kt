// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.core

import ing.fuyaoskyrocket.keyboard.profiles.decoderMethod
import ing.fuyaoskyrocket.keyboard.profiles.isMandarin
import ing.fuyaoskyrocket.keyboard.profiles.learningDictionary
import ing.fuyaoskyrocket.keyboard.profiles.traditionalOutput
import ing.fuyaoskyrocket.keyboard.core.data.DataManager
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.nativeime.NativeDecoder
import ing.fuyaoskyrocket.keyboard.nativeime.NativeLexicons
import ing.fuyaoskyrocket.keyboard.nativeime.NativeWord
import ing.fuyaoskyrocket.keyboard.profiles.KeyboardProfile

/** Keep editing and exact dictionary lookup available even when no predictor is installed. */
internal object NativeCandidates {
    fun lookup(
        profile: KeyboardProfile, raw: String, personal: Boolean, evidence: KeyEvidence?,
        prefix: String, session: NativeDecoder.Session
    ): List<NativeWord> {
        val method = profile.decoderMethod(raw)
        val pinyin = method == "pinyin"
        val mixed = pinyin && profile.mixed
        // Context is the confirmed part of this composition. This path never reads the editor.
        val base = NativeLexicons.decode(method, raw, profile.fuzzy, profile.abbreviate, profile.correct, 256,
            context = prefix, mixed = mixed, session = session,
            personal = if (personal && profile.isMandarin) LocalLearning.sentenceSource(method) else null)
        val personalHits = if (personal) {
            LocalLearning.recall("native:$method", profile.learningDictionary, raw, raw.takeIf { pinyin })
        } else emptyList()
        if (!profile.isMandarin) {
            val original = if (profile.method == "english") listOf(NativeWord(raw, raw.length)) else emptyList()
            val (preferred, others) = personalHits.partition { it.established(System.currentTimeMillis()) || it.manual }
            fun List<Recall>.items() = map { NativeWord(it.text, raw.length) }
            val matches = (base.take(1) + others.items() + base).distinctBy { it.text to it.consumed }
            // A learned frequency may reorder complete matches, never a partial choice or raw English.
            val ordered = if (personal && ModelPolicy.learning()) {
                val head = matches.take(16).takeWhile { it.consumed == raw.length && !it.correction }
                val weights = head.associateWith { LocalLearning.frequency(method,it.text) }
                head.sortedByDescending { weights.getValue(it) } + matches.drop(head.size)
            } else matches
            return distinctCandidates(original + preferred.items() + ordered)
        }
        val original = if (mixed && raw.any { it.isUpperCase() || it.isDigit() }) {
            listOf(NativeWord(raw, raw.length))
        } else emptyList()
        val learned = personalHits.filter { it.manual || mixed || it.text.all { c -> c in '㐀'..'鿿' } }
        val words = mergeMandarin(profile, raw, base, learned, original)
        val ordered = if (evidence != null && words.count { it.correction } > 1) {
            val sorted = words.filter { it.correction }.sortedByDescending {
                correctionEdit(raw, it)?.let(evidence::bonus) ?: 0.0
            }.iterator()
            words.map { if (it.correction) sorted.next() else it }
        } else words
        return if (profile.traditionalOutput) traditional(ordered) else ordered
    }

    fun mergeMandarin(
        profile: KeyboardProfile, raw: String,
        base: List<NativeWord>, learned: List<Recall>, original: List<NativeWord>
    ): List<NativeWord> {
        val preferred = learned.filter { it.exact && (it.manual || it.established(System.currentTimeMillis())) }
        val primary = base.take(1).filter { it.consumed == raw.length && !it.correction }
        fun Recall.candidate() = nativeWord ?: NativeWord(text, raw.length)
        val result = preferred.map { it.candidate() } + primary + original +
            learned.map { it.candidate() } + base
        val prioritized = prioritize(distinctCandidates(result), profile.fuzzyPriority, raw.length)
        val pins = preferred.filter { it.pinned }.mapTo(hashSetOf()) { it.text }
        return if (pins.isEmpty()) prioritized else prioritized.sortedByDescending { it.consumed == raw.length && it.text in pins }
    }

    /** Keep the preferred ordering while retaining dictionary provenance for repeated selections. */
    internal fun distinctCandidates(words: List<NativeWord>): List<NativeWord> {
        val result = linkedMapOf<Pair<String,Int>,NativeWord>()
        for (word in words) {
            val key = word.text to word.consumed
            val first = result[key]
            if (first == null) result[key] = word
            else if (word.inDictionary && !first.inDictionary || first.boundaries.isEmpty() && word.boundaries.isNotEmpty()) {
                result[key] = first.copy(inDictionary = first.inDictionary || word.inDictionary,
                    reading = first.reading.ifEmpty { word.reading }, boundaries = first.boundaries.ifEmpty { word.boundaries })
            }
        }
        return result.values.toList()
    }

    fun prioritize(words: List<NativeWord>, policy: String, length: Int): List<NativeWord> {
        if (policy == "smart" || words.none { it.fuzzy }) return words
        val promoteFuzzy = policy == "fuzzy"
        val (preferred, others) = words.partition { it.consumed == length && !it.correction && it.fuzzy == promoteFuzzy }
        return preferred + others
    }

    /** Only one unambiguous neighboring substitution can be attributed to a key contact. */
    fun correctionEdit(raw: String, word: NativeWord): KeyEdit? {
        if (!word.correction || word.fuzzy || word.consumed != raw.length || raw.any { it !in 'a'..'z' }) return null
        val intended = word.reading.replace(" ", "")
        if (raw.length != intended.length) return null
        val at = raw.indices.singleOrNull { raw[it] != intended[it] } ?: return null
        return if (PinyinLexicon.adjacent(raw[at], intended[at])) KeyEdit(at, "${raw[at]}>${intended[at]}") else null
    }

    private fun traditional(words: List<NativeWord>): List<NativeWord> {
        if (words.isEmpty()) return words
        val data = DataManager.dataDir.resolve("usr/share/opencc").absolutePath
        val joined = words.joinToString("\n") { it.text }
        val converted = SmartConversion.convertChinese(data, joined, true)?.split('\n') ?: return words
        if (converted.size != words.size) return words
        return words.mapIndexed { i, word -> word.copy(text = converted[i]) }
    }
}
