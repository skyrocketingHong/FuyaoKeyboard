// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.core

import ing.fuyaoskyrocket.keyboard.profiles.decoderMethod
import ing.fuyaoskyrocket.keyboard.profiles.isMandarin
import ing.fuyaoskyrocket.keyboard.profiles.learningDictionary
import ing.fuyaoskyrocket.keyboard.profiles.supportsMandarinModel
import ing.fuyaoskyrocket.keyboard.profiles.traditionalOutput
import ing.fuyaoskyrocket.keyboard.core.data.DataManager
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.nativeime.NativeLexicons
import ing.fuyaoskyrocket.keyboard.nativeime.NativeWord
import ing.fuyaoskyrocket.keyboard.profiles.KeyboardProfile

/** Keep editing and exact dictionary lookup available even when no predictor is installed. */
internal object NativeCandidates {
    fun lookup(
        profile: KeyboardProfile, raw: String, personal: Boolean, evidence: KeyEvidence?
    ): List<NativeWord> {
        val method = profile.decoderMethod(raw)
        val base = NativeLexicons.decode(method, raw, profile.fuzzy,
            profile.abbreviate, profile.correct, 256)
        val pinyin = method == "pinyin"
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
        val mixed = pinyin && profile.mixed
        val original = if (mixed && raw.any { it.isUpperCase() || it.isDigit() }) {
            listOf(NativeWord(raw, raw.length))
        } else emptyList()
        val extra = if (pinyin && profile.supportsMandarinModel && (mixed || raw.all { it in 'a'..'z' })) {
            TextModels.knowledgeStatus.value?.lexicon?.exact(raw).orEmpty()
                .filter { mixed || it.all { ch -> ch in '㐀'..'鿿' } }
                .map { NativeWord(it, raw.length, inDictionary = true) }
        } else emptyList()
        val learned = personalHits.filter { it.manual || mixed || it.text.all { c -> c in '㐀'..'鿿' } }
        val mixedItems = if (mixed) mixedCandidates(raw, profile) else emptyList()
        val words = mergeMandarin(profile, raw, personal, HistoryImports.candidates,
            base, learned, extra + original, mixedItems)
        if (evidence != null && words.count { it.correction } > 1) {
            val sorted = words.filter { it.correction }.sortedByDescending {
                correctionEdit(raw, it)?.let(evidence::bonus) ?: 0.0
            }.iterator()
            return words.map { if (it.correction) sorted.next() else it }
        }
        return if (profile.traditionalOutput) traditional(words) else words
    }

    /** Exact imported hits are ordered by Rime frequency. They have no invented learning events. */
    fun mergeMandarin(
        profile: KeyboardProfile, raw: String, personal: Boolean, imported: ImportedHistory?,
        base: List<NativeWord>, learned: List<Recall>, extra: List<NativeWord>, mixed: List<NativeWord>
    ): List<NativeWord> {
        val preferred = learned.filter { it.exact && (it.manual || it.established(System.currentTimeMillis())) }
        val hits = if (personal && profile.isMandarin && profile.supportsMandarinModel && imported != null) {
            imported.lookup("native:${profile.decoderMethod(raw)}", raw, LocalLearning::allowHistory)
                .map { NativeWord(it, raw.length) }
        } else emptyList()
        // Retain the exact dictionary head and any explicit personal choice ahead of imported words.
        val primary = base.take(1).filter { it.consumed == raw.length && !it.correction && (hits.isEmpty() || !it.fuzzy) }
        val result = preferred.map { NativeWord(it.text, raw.length) } + primary + hits + extra +
            learned.map { NativeWord(it.text, raw.length) } + mixed + base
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
            else if (word.inDictionary && !first.inDictionary) result[key] = first.copy(
                inDictionary = true, reading = first.reading.ifEmpty { word.reading })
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

    /** Match a short, known English word or a literal model number at either end of an input. */
    private fun mixedCandidates(raw: String, profile: KeyboardProfile): List<NativeWord> {
        if (raw.length !in 4..48 || !raw.all(Char::isLetterOrDigit)) return emptyList()
        val matches = mutableListOf<NativeWord>()
        fun combine(latin: String, code: String, prefix: Boolean) {
            if (code.any { it !in 'a'..'z' } || latin.none(Char::isLetter)) return
            val literal = latin.any { it.isUpperCase() || it.isDigit() }
            if (!literal && NativeLexicons.decode("english", latin, emptySet(), false, false, 1)
                    .none { it.text.equals(latin, true) }) return
            val exact = NativeLexicons.decode("pinyin", code, profile.fuzzy, false, false, 1)
                .firstOrNull { it.consumed == code.length && it.reading.replace(" ", "") == code } ?: return
            val text = if (prefix) latin + exact.text else exact.text + latin
            matches.add(NativeWord(text, raw.length))
        }
        for (n in minOf(10, raw.length - 2) downTo 2) {
            combine(raw.take(n), raw.drop(n), true)
            combine(raw.takeLast(n), raw.dropLast(n), false)
            if (matches.size >= 2) break
        }
        return matches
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
