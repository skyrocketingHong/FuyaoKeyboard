// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import ing.fuyaoskyrocket.keyboard.lm.SpellingAdapter

/** A spelling consumes raw keystrokes. Its label always refers to the canonical dictionary reading. */
internal class NativeSpelling(units: List<String>, method: String, fuzzy: Set<String>, mixed: Boolean) {
    data class Match(val id: Int, val cost: Int, val short: Boolean = false, val fuzzy: Boolean = false, val literal: Boolean = false)

    private val spellings = HashMap<String, MutableList<Match>>()
    private val prefixes = HashMap<String, MutableList<Match>>()
    private val omissions = HashMap<String, MutableList<Int>>()

    init {
        val root = METHODS.getValue(method)
        // Some syllables only occur inside words and therefore have no edge at the root.
        val grammar = Regex(when (root) {
            0 -> "[a-z]{2,7}|[aemon]"
            1 -> "[a-z]{1,7}[1-6]"
            2 -> "[ぁ-ゖー]"
            else -> "[a-z]"
        })
        for ((id, reading) in units.withIndex()) {
            if (!grammar.matches(reading)) {
                // Explicit mixed tokens are stored as individual ASCII labels. They never
                // participate in numeric or double-pinyin conversion, aliases or repairs.
                if (mixed && reading.length == 1 && reading[0] in "abcdefghijklmnopqrstuvwxyz0123456789.+#-_") {
                    spellings.getOrPut(reading) { mutableListOf() }.add(Match(id, 0, literal = true))
                }
                continue
            }
            val code = when (method) {
                "flypy" -> SpellingAdapter.flyKey(reading) ?: continue
                "t9" -> SpellingAdapter.digits(reading)
                "jyutping" -> reading.dropLast(1)
                else -> reading
            }
            fun add(key: String, cost: Int = 0, abbreviated: Boolean = false, alias: Boolean = false) {
                spellings.getOrPut(key) { mutableListOf() }.add(Match(id, cost, abbreviated, alias))
            }
            add(code)
            if (method == "jyutping") {
                add(reading)
                if (code.length > 1) add(code.take(1), 3700, true)
            }
            if (method == "pinyin" || method == "t9") {
                for (alias in aliases(reading, fuzzy)) {
                    val alternate = if (method == "t9") SpellingAdapter.digits(alias) else alias
                    if (alternate != code) add(alternate, 1800, alias = true)
                }
            }
            if (method == "pinyin") {
                // Store one missing key per canonical syllable, never per fuzzy or abbreviated alias.
                if (code.length >= 3) for (i in code.indices) {
                    val cut = code.removeRange(i, i + 1)
                    omissions.getOrPut(cut) { mutableListOf() }.add(id)
                }
                if (code.length > 1) add(code.take(1), 3700, true)
                if (code.length > 2 && code.take(2) in initials) add(code.take(2), 2700, true)
            }
            if (method != "romaji" && method != "english") {
                for (end in 1 until code.length) {
                    prefixes.getOrPut(code.take(end)) { mutableListOf() }
                        .add(Match(id, (if (method == "pinyin" && end >= 2) 4000 else 4600) + 250 * (code.length - end)))
                }
            }
        }
    }

    fun lookup(key: String): List<Match> = spellings[key].orEmpty()
    fun incomplete(key: String): List<Match> = prefixes[key].orEmpty()
    fun missingKey(key: String): List<Int> = omissions[key].orEmpty()

    private companion object {
        val initials = setOf("zh", "ch", "sh")
        val initialPairs = setOf("z>zh","zh>z","c>ch","ch>c","s>sh","sh>s","n>l","l>n","f>h","h>f","r>l","l>r")
        val finalPairs = setOf("an>ang","ang>an","en>eng","eng>en","in>ing","ing>in","on>ong","ong>on",
            "ian>iang","iang>ian","uan>uang","uang>uan")

        // A setting names typed > intended. Expand back from a dictionary syllable, once at each end.
        fun aliases(code: String, rules: Set<String>): Set<String> {
            if (rules.isEmpty()) return emptySet()
            val initial = if (code.take(2) in initials) code.take(2) else code.take(1)
            val forms = mutableSetOf(code)
            for (rule in initialPairs) {
                if (rule in rules && initial == rule.substringAfter('>')) {
                    forms += rule.substringBefore('>') + code.drop(initial.length)
                }
            }
            val bases = forms.toList()
            for (rule in finalPairs) {
                if (rule !in rules) continue
                val tail = rule.substringAfter('>')
                for (form in bases) if (form.endsWith(tail)) {
                    forms += form.dropLast(tail.length) + rule.substringBefore('>')
                }
            }
            forms.remove(code)
            return forms
        }
    }
}

/** Preserve the originating raw offset. A digraph such as kya cannot be split halfway through a tap. */
internal data class Kana(val text: String, val offsets: List<Int>) {
    val katakana get() = text.map { if (it in 'ぁ'..'ゖ') it + 0x60 else it }.joinToString("")

    companion object {
        private val table = buildMap {
            for ((key, row) in mapOf("" to "あいうえお", "k" to "かきくけこ", "s" to "さしすせそ",
                "t" to "たちつてと", "n" to "なにぬねの", "h" to "はひふへほ", "m" to "まみむめも",
                "r" to "らりるれろ", "g" to "がぎぐげご", "z" to "ざじずぜぞ", "d" to "だぢづでど",
                "b" to "ばびぶべぼ", "p" to "ぱぴぷぺぽ", "x" to "ぁぃぅぇぉ", "l" to "ぁぃぅぇぉ")) {
                for ((i, ch) in row.withIndex()) put(key + "aiueo"[i], ch.toString())
            }
            for ((key, base) in mapOf("ky" to "き", "sh" to "し", "sy" to "し", "ch" to "ち", "ty" to "ち",
                "ny" to "に", "hy" to "ひ", "my" to "み", "ry" to "り", "gy" to "ぎ", "j" to "じ",
                "jy" to "じ", "zy" to "じ", "by" to "び", "py" to "ぴ", "xy" to "", "ly" to "")) {
                for ((i, ch) in "ゃゅょ".withIndex()) put(key + "auo"[i], base + ch)
            }
            putAll(mapOf("ya" to "や", "yu" to "ゆ", "yo" to "よ", "wa" to "わ", "wo" to "を",
                "wi" to "うぃ", "we" to "うぇ", "shi" to "し", "chi" to "ち", "tsu" to "つ",
                "fu" to "ふ", "ji" to "じ", "xtu" to "っ", "ltu" to "っ", "xtsu" to "っ",
                "ltsu" to "っ", "fa" to "ふぁ", "fi" to "ふぃ", "fe" to "ふぇ", "fo" to "ふぉ",
                "she" to "しぇ", "che" to "ちぇ", "je" to "じぇ", "vu" to "ゔ", "-" to "ー"))
        }

        fun convert(raw: String): Kana {
            // The greeting particle is pronounced "wa" but written は.
            val input = when (raw) {
                "konnichiwa", "konbanwa" -> raw.dropLast(2) + "ha"
                else -> raw
            }
            val offsets = mutableListOf(0)
            val text = StringBuilder()
            var pos = 0
            while (pos < input.length) {
                val c = input[pos]
                val next = input.getOrNull(pos + 1)
                val match = when {
                    c == 'n' && next == '\'' -> "ん" to 2
                    c == 'n' && next == 'n' && input.getOrNull(pos + 2)?.let { it in "aiueoy" } != true -> "ん" to 2
                    c == 'n' && (next == null || next !in "aiueoy") -> "ん" to 1
                    c == next && c in "bcdfghjklmpqrstvwxyz" -> "っ" to 1
                    else -> (minOf(input.length - pos, 4) downTo 1).firstNotNullOfOrNull { size ->
                        table[input.substring(pos, pos + size)]?.let { it to size }
                    }
                } ?: break
                pos += match.second
                text.append(match.first)
                repeat(match.first.length - 1) { offsets += -1 }
                offsets += pos
            }
            return Kana(text.toString(), offsets)
        }
    }
}
