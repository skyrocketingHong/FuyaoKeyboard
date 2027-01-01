// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import java.io.File
import kotlin.math.abs
import kotlin.math.ln

/** A compact offset index over the shipped FuyaoRime tables. No user DB or live
 * Rime session is opened on the prediction thread. Verify every hash hit. */
internal class PinyinLexicon private constructor(
    private val tables: List<Table>,
    private val english: Map<String, String>
) {
    private class Table(val bytes: ByteArray) {
        val partial = mutableSetOf<String>()
        private val index: LongArray
        private val phrases: LongArray

        init {
            val lines = bytes.count { it == LF }
            require(lines <= 850000)
            val offsets = LongArray(lines + 1)
            val words = LongArray(lines + 1)
            var wordCount = 0
            var count = 0
            var start = 0
            var field = 0
            var wordHash = 1
            var wordSize = 0
            var hash = 0
            for (i in bytes.indices) {
                val b = bytes[i]
                if (b == LF) {
                    start = i + 1
                    field = 0
                    hash = 0
                    wordHash = 1
                } else if (b == TAB) {
                    if (field == 0) wordSize = i - start
                    if (field == 1 && hash != 0 && bytes[start] != '#'.code.toByte() && i - start <= 128) {
                        if (wordSize == 3 && i - start in 6..10) {
                            val code = bytes.decodeToString(start + 4, i)
                            for (length in 1 until code.length) partial.add(code.take(length))
                        }
                        offsets[count++] = (hash.toLong() shl 32) or start.toLong()
                        if (wordSize in 3..18) words[wordCount++] = (wordHash.toLong() shl 32) or start.toLong()
                    }
                    field++
                } else if (field == 0) wordHash = wordHash * 31 + b
                else if (field == 1 && b != SPACE) hash = hash * 31 + b
            }
            index = offsets.copyOf(count).apply { sort() }
            phrases = words.copyOf(wordCount).apply { sort() }
        }

        private inline fun matching(word: ByteArray, use: (String) -> Unit) {
            val hash = word.contentHashCode()
            var i = firstOffset(hash, phrases)
            while (i < phrases.size && phrases[i] shr 32 == hash.toLong()) {
                val start = phrases[i++].toInt()
                if (start + word.size >= bytes.size || bytes[start + word.size] != TAB ||
                    !word.indices.all { bytes[start + it] == word[it] }) continue
                var end = start + word.size + 1
                while (end < bytes.size && bytes[end] != LF && end - start < 160) end++
                use(bytes.decodeToString(start + word.size + 1, end))
            }
        }

        inline fun readings(word: ByteArray, add: (List<String>, Int) -> Unit) = matching(word) { entry ->
            val fields = entry.split('\t')
            if (fields.size != 2) return@matching
            val syllables = fields.first().trim().split(' ')
            if (syllables.size != word.size / 3 ||
                syllables.any { it.length !in 1..6 || it.any { c -> c !in 'a'..'z' } }) return@matching
            add(syllables, fields.last().trim().toIntOrNull() ?: 1)
        }

        fun contains(word: ByteArray): Boolean {
            if (word.size !in 6..15) return false
            matching(word) { entry ->
                // Obscure names and partial phrases also occur in the base dictionary.
                val frequency = entry.substringAfterLast('\t').trim().toIntOrNull()
                if (frequency != null && frequency >= 1000) return true
            }
            return false
        }

        private fun firstOffset(hash: Int, entries: LongArray = index): Int {
            val result = entries.binarySearch(hash.toLong() shl 32)
            return if (result < 0) -result - 1 else result
        }

        fun hasHash(hash: Int): Boolean {
            val i = firstOffset(hash)
            return i < index.size && index[i] shr 32 == hash.toLong()
        }

        fun lookup(key: String, add: (String, Int, String) -> Unit) {
            val hash = key.hashCode()
            var i = firstOffset(hash)
            val limit = minOf(index.size, i + 512)
            while (i < limit && index[i] shr 32 == hash.toLong()) {
                val start = index[i++].toInt()
                var end = start
                while (end < bytes.size && bytes[end] != LF && end - start < 160) end++
                val parts = bytes.decodeToString(start, end).split('\t')
                if (parts.size != 3 || parts[1].replace(" ", "") != key) continue
                val word = parts.first()
                if (word.isEmpty() || word.length > 24 || !word.all { it in '㐀'..'鿿' }) continue
                add(word, parts.last().trim().toIntOrNull()?.coerceAtLeast(1) ?: 1, parts[1])
            }
        }
    }

    fun frequencies(raw: String): Map<String, Int> = buildMap {
        for (table in tables) table.lookup(raw) { word, frequency, _ ->
            put(word, maxOf(get(word) ?: 0, frequency))
        }
    }

    fun forEachReading(word: String, visit: (List<String>) -> Boolean): Boolean {
        val bytes = word.encodeToByteArray()
        for (table in tables) table.readings(bytes) { parts, _ ->
            if (!visit(parts)) return false
        }
        return true
    }

    // Reverse lookup is confined to the packaged tables, never the Rime user database.
    fun reading(word: String, code: String): List<String>? {
        val utf8 = word.encodeToByteArray()
        var best: List<String>? = null
        var quality = Int.MIN_VALUE
        for (table in tables) table.readings(utf8) { syllables, frequency ->
            val full = syllables.joinToString("")
            val initials = syllables.joinToString("") { it.first().toString() }
            val match = if (code.startsWith(full)) 2 else if (code.startsWith(initials)) 1 else 0
            val score = match * 100000000 + frequency.coerceIn(1, 99999999)
            if (score > quality) {
                best = syllables
                quality = score
            }
        }
        return best
    }

    /** Check the actual first choice independently of typo search. A high-frequency exact
     * alternative or disabled correction must not disable protection for native fuzzy input. */
    fun nativeAlias(raw: String, word: String, fuzzy: FuzzyPinyin): Boolean {
        if (!fuzzy.active || raw.length !in 1..128 || word.length !in 1..minOf(32, raw.length) ||
            word.any { it !in '㐀'..'鿿' }) return false
        // Walk the word and spelling together. Keep exact and fuzzy paths separate for polyphones.
        val exact = Array(word.length + 1) { mutableSetOf<Int>() }
        val accepted = Array(word.length + 1) { mutableSetOf<Int>() }
        exact[0].add(0)
        accepted[0].add(0)
        for (start in word.indices) {
            if (accepted[start].isEmpty()) continue
            for (end in start+1..minOf(word.length, start+6)) {
                val utf8 = word.substring(start,end).encodeToByteArray()
                for (table in tables) table.readings(utf8) { parts, _ ->
                    if (exact[start].isNotEmpty()) {
                        val code = parts.joinToString("")
                        for (offset in exact[start]) if (raw.startsWith(code, offset)) exact[end].add(offset+code.length)
                    }
                    accepted[end].addAll(fuzzy.advance(raw, accepted[start], parts))
                }
                if (raw.length in exact.last()) return false
            }
        }
        return raw.length in accepted.last()
    }

    fun commonPhrase(word: String): Boolean {
        val utf8 = word.encodeToByteArray()
        return tables.any { it.contains(utf8) }
    }

    // Only resolve learned suffixes to complete words in the current local
    // dictionary. Build the reverse index only after a matching pair exists.
    private val englishById by lazy { english.keys.associateBy(::learningId) }
    fun isEnglish(raw: String) = raw in english
    fun englishCompletion(ids: List<String>): String? =
        ids.firstNotNullOfOrNull { abbreviationById[it] ?: englishById[it] }

    private data class Path(val text: String, val cost: Double)

    private fun wordCost(text: String, frequency: Int): Double {
        val penalty = if (text.length == 1) 21.0 else 17.0
        return (penalty - ln(frequency.toDouble())).coerceAtLeast(1.0)
    }

    /** Keep competing segmentations all the way to the last byte, including
     * alternatives with the same last word. Only complete paths may be committed. */
    fun sentences(raw: String, checkActive: () -> Unit = {}, joint: Boolean = false,
                  firstCost: ((String) -> Double)? = null): List<String> {
        if (raw.length !in (if (joint) 2 else 4)..128 || raw.any { it !in 'a'..'z' }) return emptyList()
        val beams = Array(raw.length + 1) { mutableListOf<Path>() }
        beams[0].add(Path("", 0.0))
        for (start in raw.indices) {
            checkActive()
            val beam = beams[start].sortedBy { it.cost }.distinctBy { it.text }.take(8)
            if (beam.isEmpty()) continue
            for (end in start + 1..minOf(raw.length, start + 24)) {
                val key = raw.substring(start, end)
                val words = mutableListOf<Path>()
                for (table in tables) table.lookup(key) { text, frequency, _ ->
                    words.add(Path(text, wordCost(text, frequency)))
                }
                val lexical = words.sortedBy { it.cost }
                if (!joint || start > 0 || firstCost == null) {
                    val selected = if (joint) lexical.distinctBy { it.text }.take(8) else lexical.take(5)
                    for (word in selected) {
                        for (prefix in beam) beams[end].add(Path(prefix.text + word.text, prefix.cost + word.cost))
                    }
                } else {
                    // Keep strong lexical paths while allowing a less frequent homophone
                    // to survive pruning when its first character fits the editor prefix.
                    val unique = lexical.distinctBy { it.text }
                    val adjusted = unique.map { Path(it.text, it.cost + firstCost(it.text)) }
                    beams[end].addAll((adjusted.take(3) + adjusted.sortedBy { it.cost }).distinctBy { it.text }.take(8))
                }
            }
        }
        val exact = beams.last().sortedBy { it.cost }.map { it.text }.distinct().take(8)
        if (!joint && exact.isNotEmpty()) return exact
        // Keep exact Pinyin first. Only bridge a known English word when both
        // Chinese sides parse completely. Never emit arbitrary leftover keys.
        val suffixes by lazy { fragments(raw, true, checkActive) }
        val mixed = mutableListOf<Path>()
        for (start in raw.indices) {
            val before = beams[start].minByOrNull { it.cost } ?: continue
            for (end in start + 3..minOf(start + 20, raw.length)) {
                val word = raw.substring(start, end)
                val spelling = english[word] ?: continue
                fun addEnglish(before: Path, after: Path, token: String) {
                    val cost = before.cost + after.cost
                    mixed.add(Path(before.text + token + after.text, cost))
                    if (joint && start == 0) {
                        val variants = listOf(word, word.replaceFirstChar { it.uppercase() }, word.uppercase())
                        for (form in variants.distinct()) {
                            if (form != token) mixed.add(Path(form + after.text, cost + 0.5))
                        }
                    }
                }
                if (start == 0 && end == raw.length) {
                    if (joint) addEnglish(before, Path("", 0.0), spelling)
                    continue
                }
                val after = if (end == raw.length) Path("", 0.0) else suffixes[end] ?: continue
                // A leading acronym can carry case (e.g. CPU). Keep the existing
                // lowercase spelling for suffixes learned from mixed Chinese input.
                val token = if (start == 0) spelling else word
                addEnglish(before, after, token)
            }
        }
        return exact + mixed.sortedBy { it.cost }.map { it.text }.distinct().take(3)
    }

    /** Best exact paths to every reachable cut from either end. A typo can
     * then be repaired inside one word without re-decoding the entire sentence. */
    private fun fragments(raw: String, reverse: Boolean, checkActive: () -> Unit): Array<Path?> {
        val paths = arrayOfNulls<Path>(raw.length + 1)
        paths[if (reverse) raw.length else 0] = Path("", 0.0)
        for (cut in if (reverse) raw.length downTo 1 else raw.indices) {
            val known = paths[cut] ?: continue
            checkActive()
            val remaining = if (reverse) cut else raw.length - cut
            for (size in 1..minOf(remaining, 24)) {
                val next = if (reverse) cut - size else cut + size
                val key = if (reverse) raw.substring(next, cut) else raw.substring(cut, next)
                for (table in tables) table.lookup(key) { word, frequency, _ ->
                    val cost = known.cost + wordCost(word, frequency)
                    if (cost < (paths[next]?.cost ?: Double.POSITIVE_INFINITY)) {
                        paths[next] = Path(if (reverse) word + known.text else known.text + word, cost)
                    }
                }
            }
        }
        return paths
    }

    data class Repair(val text: String, val pattern: String, val cost: Double, val strongEdit: Boolean,
                      val keyEdit: KeyEdit? = null, val keyBonus: Double = 0.0)
    enum class Spelling { Exact, Incomplete, Ambiguous, Invalid }
    data class Repairs(val spelling: Spelling, val recalled: List<Repair>, val nativeAlias: Boolean = false) {
        fun shortlist(native: Collection<String>, paths: List<String>, preference: (String) -> Double): List<Repair> {
            if (spelling == Spelling.Exact) return emptyList()
            val limit = if (spelling == Spelling.Invalid) 16 else 12
            return recalled.filterNot { it.text in native || it.text in paths }
                .sortedBy { it.cost - preference(it.pattern) - it.keyBonus }.take(limit)
        }

        fun display(candidates: List<Repair>, native: Collection<String>, paths: List<String>, raw: String,
                    context: String, scores: Map<String, Float>, preference: (String) -> Double): List<Repair> {
            val bestPath = paths.mapNotNull(scores::get).maxOrNull()
            val best = listOfNotNull(native.firstOrNull()?.let(scores::get), bestPath).maxOrNull()
            val limit = if (spelling == Spelling.Invalid) CORRECTION_LIMIT else 1
            fun supported(repair: Repair): Boolean {
                val score = scores[repair.text] ?: return false
                if (best == null) return false
                val adjacent = repair.pattern.length == 3
                // Four or more decoded characters supply their own context even in an empty editor.
                // Rime's first result may itself be fuzzy. A long edit must beat *every*
                // unedited path by a wider margin than a partial or fuzzy first result.
                if (adjacent && repair.text.length >= 4 && score >= -5f && score - best > 1.1f &&
                    (bestPath == null || score - bestPath > 2f)) return true
                if (context.isBlank()) return false
                if (spelling == Spelling.Incomplete)
                    return adjacent && raw.length >= 4 && score >= -6f && score - best > 1.7f
                return score >= -4f && score - best > (if (adjacent) 2.5f else 4f)
            }
            return candidates.filter {
                when (spelling) {
                    Spelling.Exact -> false
                    Spelling.Incomplete -> supported(it)
                    Spelling.Ambiguous -> it.strongEdit || preference(it.pattern) > 0 || supported(it)
                    Spelling.Invalid -> {
                        // A short Latin code can look like broken Pinyin. Adding or deleting a
                        // letter has many accidental matches, especially within one syllable.
                        val score = scores[it.text]
                        val shortEdit = raw.length <= 6 && it.pattern.length == 2
                        when {
                            native.isEmpty() -> true
                            raw.length <= 2 -> supported(it)
                            score == null -> preference(it.pattern) > 0 || candidates.none { entry -> entry.text in scores }
                            shortEdit -> score >= -6.8f
                            else -> score >= -7.8f
                        }
                    }
                }
            }.sortedByDescending {
                (scores[it.text] ?: -12f) - 0.12 * it.cost + preference(it.pattern) + it.keyBonus +
                    if (it.pattern.length == 3) 0.4 else 0.0
            }.take(limit)
        }
    }

    /** Corrections are explicitly selectable alternatives, never silent replacements. */
    fun corrections(raw: String, checkActive: () -> Unit = {}): List<String> =
        repairs(raw, checkActive).recalled.map { it.text }

    fun repairs(raw: String, checkActive: () -> Unit = {}, unified: Boolean = false,
                evidence: KeyEvidence? = null): Repairs {
        val none = Repairs(Spelling.Exact, emptyList())
        if (raw.length !in 2..(if (unified) 128 else 80) || raw.any { it !in 'a'..'z' } || tables.isEmpty()) return none
        val exact = frequencies(raw)
        if (exact.keys.any { it.length == 1 }) return none
        val prefixes = fragments(raw, false, checkActive)
        val original = prefixes.last()
        val spelling = when {
            exact.values.any { it >= 1000 } -> Spelling.Exact
            original != null -> Spelling.Ambiguous
            (maxOf(0, raw.length - 5) until raw.length).any { i ->
                prefixes[i] != null && tables.any { raw.substring(i) in it.partial }
            } -> Spelling.Incomplete
            else -> Spelling.Invalid
        }
        val suffixes = fragments(raw, true, checkActive)
        val hits = mutableMapOf<String, Repair>()
        val syllables = mutableSetOf<String>()
        val fuzzy = evidence?.fuzzy?.takeIf { it.active }
        val aliases = mutableSetOf<String>()
        fun collect(key: String, before: Path, after: Path, pattern: String, penalty: Double,
                    offset: Int, position: Int, end: Int) {
            var single: Repair? = null
            val edit = KeyEdit(offset + position, pattern)
            for (table in tables) table.lookup(key) { word, frequency, reading ->
                if (word.length == 1 && before.text.isEmpty() && after.text.isEmpty() &&
                    raw.length <= 3 && penalty > 0) return@lookup
                val text = before.text + word + after.text
                if (text in aliases) return@lookup
                if (fuzzy != null && fuzzy.equivalent(raw.substring(offset, end), reading)) {
                    aliases.add(text)
                    hits.remove(text)
                    return@lookup
                }
                val cost = before.cost + wordCost(word, frequency) + after.cost + penalty
                if (original != null && cost + ln(2.0) >= original.cost) return@lookup
                // Splitting an accidental extra key into its own full syllable can look valid.
                // Require a much cheaper complete parse, not just a different nearby letter.
                val structural = pattern.length != 3 && original != null && cost + 10 < original.cost &&
                    word.length >= 2 && frequency >= 1000 && original.text.length > text.length
                val prior = hits[text]
                // Several edit paths can produce the same word. Never attribute an ambiguous
                // substitution to the first matching letter in the input.
                val unique = prior == null || prior.keyEdit == edit ||
                    (prior.pattern == pattern && pattern.length != 3)
                val repair = Repair(text, pattern, cost, structural, edit.takeIf { unique },
                    if (unique) evidence?.bonus(edit) ?: 0.0 else 0.0)
                if (text != original?.text && (prior == null || cost < prior.cost)) hits[text] = repair
                else if (prior != null && !unique) hits[text] = prior.copy(keyEdit = null, keyBonus = 0.0)
                if (original == null && text.length == 1 && cost < (single?.cost ?: Double.POSITIVE_INFINITY)) {
                    single = repair
                }
            }
            single?.let { syllables.add(it.text) }
        }

        // Use polynomial hashes to test single edits before allocating a corrected code.
        // lookup() always checks the actual bytes, including for hash collisions.
        val powers = IntArray(26)
        powers[0] = 1
        for (i in 1..25) powers[i] = powers[i - 1] * 31
        for (start in raw.indices) {
            val before = prefixes[start] ?: continue
            checkActive()
            for (end in start + 1..minOf(raw.length, start + 25)) {
                val after = suffixes[end] ?: continue
                if (original != null && before.cost + after.cost + 1.0 >= original.cost) continue
                val key = raw.substring(start, end)
                val hash = key.hashCode()
                var prefix = 0
                for (pos in 0..key.length) {
                    val scale = powers[key.length - pos]
                    if (raw.length >= 3 && key.length < 24) {
                        for (letter in 'a'..'z') {
                            val inserted = hash + (prefix * 30 + letter.code) * scale
                            if (tables.any { it.hasHash(inserted) })
                                collect(key.replaceRange(pos, pos, letter.toString()), before, after, ">$letter", 1.2, start, pos, end)
                        }
                    }
                    if (pos == key.length) break
                    val input = key[pos]
                    val unit = powers[key.lastIndex - pos]
                    for (letter in neighbours.getValue(input)) {
                        val changed = hash + (letter - input) * unit
                        if (tables.any { it.hasHash(changed) })
                            collect(key.replaceRange(pos, pos + 1, letter.toString()), before, after, "$input>$letter", 0.0, start, pos, end)
                    }
                    if (raw.length >= 3 && key.length > 1) {
                        val removed = hash - (prefix * 30 + input.code) * unit
                        if (tables.any { it.hasHash(removed) }) {
                            val repeated = key.getOrNull(pos - 1) == input || key.getOrNull(pos + 1) == input
                            collect(key.removeRange(pos, pos + 1), before, after,
                                if (repeated) "$input$input>$input" else "$input>", if (repeated) 0.3 else 1.0, start, pos, end)
                        }
                        if (pos < key.lastIndex && input != key[pos + 1]) {
                            val other = key[pos + 1]
                            val swapped = hash + (other - input) * 30 * powers[key.lastIndex - pos - 1]
                            if (tables.any { it.hasHash(swapped) }) collect(
                                key.replaceRange(pos, pos + 2, "$other$input"), before, after, "$input$other>$other$input", 0.5, start, pos, end)
                        }
                    }
                    prefix = prefix * 31 + input.code
                }
            }
        }
        val ordered = hits.values.sortedBy { it.cost - it.keyBonus }
        val primary = syllables.toMutableSet()
        for (item in ordered) {
            if (primary.size >= CORRECTION_LIMIT) break
            primary.add(item.text)
        }
        return Repairs(spelling, (ordered.filter { it.text in primary } +
            ordered.filterNot { it.text in primary }).take(RECALL_LIMIT), nativeAlias = aliases.isNotEmpty())
    }

    companion object {
        const val CORRECTION_LIMIT = 8
        private const val RECALL_LIMIT = 32

        // Alphabet key centres in half-key units relative to Q. Shift is 1.5 keys wide.
        private val neighbours = run {
            val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
            val keys = rows.flatMapIndexed { y, row ->
                row.mapIndexed { i, c -> Triple(c, 10 - row.length + 2 * i, y) }
            }
            keys.associate { (letter, x, y) ->
                letter to keys.filter { (c, u, v) ->
                    c != letter && abs(u - x) <= 2 && abs(v - y) <= 1
                }.map { it.first }
            }
        }

        internal fun adjacent(typed: Char, intended: Char) = intended in neighbours[typed].orEmpty()

        private const val LF: Byte = 10
        private const val TAB: Byte = 9
        private const val SPACE: Byte = 32
        private val englishFiles = listOf("en", "en_ext").map { "en_dicts/$it.dict.yaml" }
        private val chineseFiles = listOf("8105", "base").map { "cn_dicts/$it.dict.yaml" }
        private val abbreviations = setOf("app", "wifi", "pdf", "cpu", "gpu", "npu", "usb", "api", "vpn")
        private val abbreviationById by lazy { abbreviations.associateBy(::learningId) }

        fun stamp(dir: File) = (chineseFiles + englishFiles).fold(0L) { stamp, file ->
            stamp * 31 + dir.resolve(file).lastModified()
        }

        fun load(dir: File): PinyinLexicon {
            val root = dir.canonicalFile
            fun table(name: String, maxBytes: Long) = root.resolve(name).takeIf {
                it.canonicalFile == it && it.isFile && it.length() in 1..maxBytes
            }
            val tables = chineseFiles.mapNotNull { file ->
                table(file, 24000000)?.let { Table(it.readBytes()) }
            }
            // Minimal Chinese-only schema packages may omit the English tables.
            val english = abbreviations.associateWith { it.uppercase() }.toMutableMap()
            for (file in englishFiles) {
                table(file, 2 * 1024 * 1024)?.useLines { lines ->
                    for (line in lines) {
                        if (english.size >= 65536) break
                        val code = line.substringBefore('\t').lowercase()
                        if (code.length in 3..20 && code.all { it in 'a'..'z' } &&
                            line.substringAfter('\t', "").substringBefore('\t').equals(code, ignoreCase = true)) {
                            english[code] = line.substringBefore('\t')
                        }
                    }
                }
            }
            return PinyinLexicon(tables, english)
        }
    }
}
