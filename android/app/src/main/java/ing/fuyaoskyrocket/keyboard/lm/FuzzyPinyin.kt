// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.rime.RimeConfigLeaf
import ing.fuyaoskyrocket.keyboard.rime.RimeMenuSwitch

/** Mirror the supported, directional Rime aliases. Never compile a schema string as a regex. */
internal class FuzzyPinyin private constructor(private val rules: List<Rule>) {
    private data class Rule(val from: String, val to: String, val prefix: Boolean, val exclude: Char? = null) {
        fun apply(syllable: String): String? {
            if (!prefix) return if (syllable.endsWith(from)) syllable.dropLast(from.length) + to else null
            if (!syllable.startsWith(from)) return null
            val tail = syllable.drop(from.length)
            if (exclude != null && (tail.isEmpty() || tail.first() == exclude)) return null
            return to + tail
        }
    }

    val active get() = rules.isNotEmpty()

    // Rime applies algebra in order. A changed initial and final may belong to the same syllable.
    private fun spellings(syllable: String): List<String> {
        val variants = arrayListOf(syllable)
        for (rule in rules) {
            for (i in variants.indices) {
                val alias = rule.apply(variants[i]) ?: continue
                if (alias.length in 1..7 && alias !in variants) variants.add(alias)
                if (variants.size >= 16) return variants
            }
        }
        return variants
    }

    /** Each step keeps only reachable offsets. Many equivalent paths cannot explode into a product. */
    fun advance(typed: String, starts: Set<Int>, syllables: List<String>): Set<Int> {
        var positions = starts
        for (syllable in syllables) {
            if (positions.isEmpty() || syllable.length !in 1..6) return emptySet()
            val forms = spellings(syllable)
            positions = buildSet {
                for (offset in positions) for (form in forms) {
                    if (typed.startsWith(form, offset)) add(offset + form.length)
                }
            }
        }
        return positions
    }

    fun equivalent(typed: String, reading: String): Boolean {
        if (!active || typed.length !in 1..128 || reading.length !in 1..160 ||
            typed == reading.replace(" ", "")) return false
        return typed.length in advance(typed, setOf(0), reading.split(' '))
    }

    /** For a manual backspace, compare the replaced letter with the final syllable at that position.
     * Without visible syllable boundaries, consider only spans overlapping the one changed key. */
    fun explainsReplacement(code: String, preedit: String, edit: KeyEdit): Boolean {
        if (!active) return false
        val old = code.replaceRange(edit.index, edit.index + 1, edit.pattern.first().toString())
        val parts = preedit.split(' ', '\'').filter(String::isNotEmpty)
        if (parts.size > 1 && parts.joinToString("") == code && parts.all { it.length <= 6 })
            return equivalent(old, parts.joinToString(" "))
        for (start in maxOf(0,edit.index-5)..edit.index) {
            for (end in edit.index+1..minOf(code.length,start+6)) {
                if (old.substring(start, end) in spellings(code.substring(start, end))) return true
            }
        }
        return false
    }

    fun effective(switches: List<RimeMenuSwitch>): FuzzyPinyin {
        val control = switches.firstOrNull { it.name in switchNames || it.options.any(switchNames::contains) }
            ?: return this
        val enabled = if (control.options.isEmpty()) control.index != 0
            else control.options.getOrNull(control.index) in switchNames
        // A switch can gate deployed aliases but cannot define their directions on its own.
        return if (enabled) this else None
    }

    companion object {
        val None = FuzzyPinyin(emptyList())
        private val switchNames = setOf("fuzzy", "fuzzy_pinyin", "fuzzy_syllable", "fuzzy_syllables", "mohu")

        fun fromDirections(directions: Set<String>): FuzzyPinyin {
            val rules = directions.mapNotNull { direction ->
                val typed = direction.substringBefore('>')
                val canonical = direction.substringAfter('>')
                if (!literal(typed) || !literal(canonical) || typed == canonical) return@mapNotNull null
                val initial = canonical.first() !in "aeiou"
                Rule(canonical, typed, initial, 'h'.takeIf { initial && typed == canonical + "h" })
            }
            return if (rules.isEmpty()) None else FuzzyPinyin(rules)
        }

        fun from(leaves: List<RimeConfigLeaf>): FuzzyPinyin {
            val rules = leaves.asSequence().filter { it.path.trimStart('/').startsWith("speller/algebra/") }
                .flatMap { parse(it.value) }.distinct().take(256).toList()
            return if (rules.isEmpty()) None else FuzzyPinyin(rules)
        }

        private fun literal(text: String) = text.length in 1..6 && text.all { it in 'a'..'z' }

        /** Expand literal initial/final substitutions and the two captured-letter forms used by
         * the packaged schema. Unsupported algebra belongs to Rime and cannot run inside the IME. */
        private fun parse(rule: String): List<Rule> {
            if (rule.length > 100) return emptyList()
            val fields = rule.split('/')
            if (fields.size != 4 || fields[0] !in setOf("derive", "fuzz") || fields.last().isNotEmpty())
                return emptyList()
            val prefix = fields[1].startsWith('^')
            if (prefix == fields[1].endsWith('$')) return emptyList()
            val from = if (prefix) fields[1].drop(1) else fields[1].dropLast(1)
            val to = fields[2]
            if (literal(from) && literal(to)) return listOf(Rule(from, to, prefix))
            if (!from.startsWith("([") || !to.startsWith("$1")) return emptyList()
            val group = from.substringAfter("([").substringBefore("])")
            if (!literal(group)) return emptyList()
            val suffix = from.substringAfter("])", "")
            val replacement = to.drop(2)
            if (prefix && suffix.length == 6 && suffix.startsWith("([^") && suffix.endsWith("])") &&
                suffix[3] in 'a'..'z' && replacement.endsWith("$2") && literal(replacement.dropLast(2)))
                return group.map { Rule(it.toString(), it + replacement.dropLast(2), true, suffix[3]) }
            if (!literal(suffix) || replacement.isNotEmpty() && !literal(replacement)) return emptyList()
            return group.map { Rule(it + suffix, it + replacement, prefix) }
        }
    }
}
