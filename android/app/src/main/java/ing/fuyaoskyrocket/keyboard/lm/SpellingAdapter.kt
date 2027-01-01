// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

/** Only adapt deployed encodings with known key semantics. Keep native indexes and the original raw code. */
internal class SpellingAdapter(private val syllables: Set<String>, private val enhanced: Boolean = false) {
    private val numeric = syllables.groupBy { digits(it) }
    private val flypy = syllables.mapNotNull { s -> flyKey(s)?.let { it to s } }.groupBy({it.first},{it.second})

    fun paths(id: String, raw: String): List<String> {
        val t9 = id=="t9"
        if (raw.length !in 2..64 || if (t9) raw.any { it !in '2'..'9' }
            else id!="double_pinyin_flypy" || raw.length%2 != 0 || raw.any { it !in 'a'..'z' }) return emptyList()
        val beams=Array(raw.length+1) { mutableListOf<Pair<String,Int>>() }
        beams[0].add("" to 0)
        for (i in raw.indices) {
            if (beams[i].isEmpty()) continue
            val prefixes=beams[i].sortedBy { it.second }.distinctBy { it.first }.take(16)
            for (n in (if (t9) 1..6 else 2..2)) {
                if (i+n>raw.length) break
                val key=raw.substring(i,i+n)
                val span=(if (t9) numeric else flypy)[key] ?: continue
                for (part in span) for ((prefix,count) in prefixes) {
                    if (prefix.length+part.length<=128) beams[i+n].add(prefix+part to count+1)
                }
            }
        }
        return beams.last().sortedBy { it.second }.map { it.first }.distinct().take(16)
    }

    fun resolve(id: String, code: String, dictionary: PinyinLexicon, native: List<String>): String? {
        val paths=paths(id,code)
        if (paths.size==1) return paths[0]
        val words=paths.associateWith(dictionary::frequencies)
        for (candidate in native.take(8)) {
            val matches=words.filterValues { candidate in it }
            if (matches.isNotEmpty()) return matches.keys.singleOrNull()
        }
        if (!enhanced || id != "t9" || code.length !in 2..64 || code.any { it !in '2'..'9' }) return null

        // A native sentence can be longer than any dictionary entry. Only
        // accept a unique complete reading across the entire native shortlist.
        var remaining = 8192
        var unique: String? = null
        for (word in native.take(8)) {
            if (word.length !in 1..minOf(32, code.length) || word.any { it !in '㐀'..'鿿' }) continue
            val path = aligned(word, code, dictionary) { --remaining >= 0 } ?: continue
            if (path.isEmpty() || unique != null && unique != path) return null
            unique = path
        }
        return unique
    }

    // One state per (character, digit offset). An empty reading after the
    // origin marks an ambiguity; propagating it avoids enumerating paths.
    private fun aligned(word: String, code: String, dictionary: PinyinLexicon, withinBudget: () -> Boolean): String? {
        val states = Array(word.length + 1) { mutableMapOf<Int, String>() }
        states[0][0] = ""
        for (start in word.indices) {
            if (states[start].isEmpty()) continue
            for (end in start + 1..minOf(word.length, start + 6)) {
                val complete = dictionary.forEachReading(word.substring(start, end)) { parts ->
                    if (!parts.all { it in syllables }) return@forEachReading true
                    val part = parts.joinToString("")
                    val keys = digits(part)
                    for ((offset, prefix) in states[start]) {
                        if (!withinBudget()) return@forEachReading false
                        val next = offset + keys.length
                        if (code.length - next !in word.length - end..6 * (word.length - end) ||
                            !code.startsWith(keys, offset)) continue
                        val reading = if (start > 0 && prefix.isEmpty()) "" else prefix + part
                        val old = states[end][next]
                        states[end][next] = if (old == null || old == reading) reading else ""
                    }
                    true
                }
                if (!complete) return "" // Exhausted the bound. Leave native selection intact.
            }
        }
        return states.last()[code.length]
    }

    companion object {
        fun supported(id: String) = id=="double_pinyin_flypy" || id=="t9"
        internal fun digits(s: String) = s.map { "22233344455566677778889999"[it-'a'] }.joinToString("")
        private val finals = mapOf("ai" to 'd',"an" to 'j',"ang" to 'h',"ao" to 'c',"ei" to 'w',
            "en" to 'f',"eng" to 'g',"ong" to 's',"ou" to 'z',"ia" to 'x',"ian" to 'm',
            "iang" to 'l',"iao" to 'n',"ie" to 'p',"in" to 'b',"ing" to 'k',"iong" to 's',
            "iu" to 'q',"ua" to 'x',"uai" to 'k',"uan" to 'r',"uang" to 'l',"ue" to 't',
            "ve" to 't',"ui" to 'v',"un" to 'y',"uo" to 'o')
        internal fun flyKey(s: String): String? {
            if (s.first() in "aoe" && s.length<=2) return if (s.length==1) s+s else s
            val initial = when (s.take(2)) { "zh" -> 'v'; "ch" -> 'i'; "sh" -> 'u'; else -> s.first() }
            val tail = when { s.first() in "aoe" -> s; s.take(2) in listOf("zh","ch","sh") -> s.drop(2); else -> s.drop(1) }
            val last=tail.singleOrNull() ?: finals[tail] ?: return null
            return "$initial$last"
        }
    }
}
