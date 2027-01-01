// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.nativeime

import ing.fuyaoskyrocket.keyboard.lm.SpellingAdapter
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Weight is the stored logarithmic ranking prior, not a user's usage count. */
internal data class NativeLexiconEntry(val text: String, val reading: String, val weight: Int)

internal enum class WordMatch { Exact, Prefix, Substring, None }

/** A list holds an immutable mapping and four bytes per hit, never a copy of the vocabulary.
 * The visible rows can be accessed in any order even if a new dictionary has been installed. */
internal class NativeWordList private constructor(
    private val dictionary: Dictionary,
    private val root: Int,
    private val sections: Array<Offsets>,
    val total: Int
) {
    val size = sections.sumOf { it.size }
    fun isEmpty() = size == 0

    private class Offsets {
        private val blocks = mutableListOf<IntArray>()
        var size = 0
            private set

        fun add(offset: Int) {
            if (size % BLOCK == 0) blocks.add(IntArray(BLOCK))
            blocks.last()[size++ % BLOCK] = offset
        }

        operator fun get(index: Int) = blocks[index / BLOCK][index % BLOCK]
    }

    operator fun get(index: Int): NativeLexiconEntry {
        if (index !in 0 until size) throw IndexOutOfBoundsException(index.toString())
        var local = index
        for (section in sections) {
            if (local < section.size) {
                val offset = section[local]
                return NativeLexiconEntry(dictionary.text(offset), dictionary.reading(offset, root), dictionary.weight(offset))
            }
            local -= section.size
        }
        error("Invalid dictionary index")
    }

    companion object {
        private const val BLOCK = 2048

        internal suspend fun scan(dict: Dictionary, root: Int, method: String, query: String): NativeWordList {
            val context = currentCoroutineContext()
            val search = query.trim().lowercase()
            val needle = search.encodeToByteArray()
            val code = spellingQuery(root, search)
            val bare = root == 1 && code.isNotEmpty() && code.none { it.isDigit() }
            val digits = root == 0 && code.isNotEmpty() && code.all { it in '2'..'9' }
            val aliases = if (code.isNotEmpty() && (digits || method == "flypy")) dict.units.map { unit ->
                if (!unit.all { it in 'a'..'z' }) unit
                else if (digits) SpellingAdapter.digits(unit)
                else SpellingAdapter.flyKey(unit) ?: unit
            } else dict.units
            val path = StringBuilder()
            val sections = Array(WordMatch.None.ordinal) { Offsets() }
            var total = 0
            var scanned = 0

            // Traverse one language only. Scratch memory is bounded by the input limit,
            // including for a malformed chain in an otherwise structurally valid file.
            fun visit(node: Int, depth: Int) {
                if (scanned++ % 512 == 0) context.ensureActive()
                require(depth <= 128)
                val length = path.length
                if (depth > 0 && code.isNotEmpty()) {
                    val part = aliases[dict.label(node)]
                    if (bare) path.append(part, 0, part.length - 1) else path.append(part)
                }
                val words = dict.wordCount(node)
                total += words
                val readingMatch = when {
                    search.isEmpty() -> WordMatch.Exact
                    code.isEmpty() || words == 0 -> WordMatch.None
                    else -> when (path.indexOf(code)) {
                        -1 -> WordMatch.None
                        0 -> if (path.length == code.length) WordMatch.Exact else WordMatch.Prefix
                        else -> WordMatch.Substring
                    }
                }
                var offset = dict.wordOffset(node)
                repeat(words) {
                    val rank = if (readingMatch == WordMatch.Exact) readingMatch
                        else minOf(readingMatch, dict.textMatch(offset, needle))
                    if (rank != WordMatch.None) sections[rank.ordinal].add(offset)
                    offset = dict.nextOffset(offset)
                }
                for (child in dict.children(node)) visit(child, depth + 1)
                path.setLength(length)
            }
            visit(root, 0)
            return NativeWordList(dict, root, sections, total)
        }

        private fun spellingQuery(root: Int, search: String): String {
            if (search.isEmpty() || search.length > 128) return ""
            val compact = search.filterNot { it.isWhitespace() || it == '\'' || it == '’' }
            return when (root) {
                0 -> compact.replace('ü', 'v').takeIf { it.all { c -> c in 'a'..'z' || c in '2'..'9' } }.orEmpty()
                1 -> compact.takeIf { it.all { c -> c in 'a'..'z' || c in '1'..'6' } }.orEmpty()
                2 -> if (search.all { it in 'a'..'z' || it in "'-" }) {
                    val kana = Kana.convert(search)
                    kana.text.takeIf { kana.offsets.last() == search.length }.orEmpty()
                } else buildString { for (c in compact) append(if (c in 'ァ'..'ヶ') c - 0x60 else c) }
                else -> compact
            }
        }
    }
}
