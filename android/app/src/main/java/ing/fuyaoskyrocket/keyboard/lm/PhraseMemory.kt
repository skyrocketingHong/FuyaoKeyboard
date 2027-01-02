// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.nativeime.NativeWord
import java.text.BreakIterator
import java.util.Locale
import kotlinx.serialization.Serializable

private val scales = listOf(2, 4, 8, 16, 32)
private fun contextId(value: String) = learningId("prefix:$value")
internal fun spellingId(code: String) = learningId("pinyin:$code")
internal fun actualId(schema: String, dictionary: String, code: String) =
    learningId("actual:$schema\u0000$dictionary\u0000$code")

internal fun isPhrase(text: String) = text.length in 2..32 && text.all { it in '㐀'..'鿿' }

private fun prefixKeys(text: String): List<String> {
    val suffix = text.takeLast(32).takeLastWhile { it in '㐀'..'鿿' }
    if (suffix.length < 2) return emptyList()
    // The final entry always describes the longest available context, even for odd lengths.
    return (scales.takeWhile { it < suffix.length } + suffix.length).map { contextId(suffix.takeLast(it)) }
}

/** All text is resolved through the encrypted vocabulary. No raw spelling or prefix in receipts. */
@Serializable internal data class PhraseEvidence(
    val epoch: Stamp? = null,
    val prefixes: List<String> = emptyList(),
    val parent: Stamp? = null,
    val cuts: List<Int> = emptyList(),
    val actual: String = "",
    val spellings: Map<Int, List<String>> = emptyMap(),
    val aliases: Set<String> = emptySet()
) {
    fun validate(key: Stamp) {
        epoch?.validate()
        require(epoch == null || epoch < key)
        require(epoch != null || prefixes.isEmpty() && parent == null)
        parent?.let {
            it.validate()
            require(it.source == key.source && it < key && prefixes.isNotEmpty())
        }
        require(prefixes.size <= scales.size && prefixes.distinct().size == prefixes.size && prefixes.all(digest::matches))
        require(cuts.size <= 29 && cuts.all { it in 2..30 } && cuts == cuts.distinct().sorted())
        require(actual.isEmpty() || digest.matches(actual))
        require(aliases.size <= 4 && aliases.all(digest::matches))
        require(spellings.size <= 3 && spellings.all { (cut, hashes) ->
            (cut == 0 || cut in cuts) && hashes.size in 1..2 && hashes.all(digest::matches)
        })
    }

    companion object {
        /** Use confirmed commits, dictionary word spans and ICU boundaries, never arbitrary character splits. */
        fun learn(word: String, context: String, choice: LearnFeedback, dictionary: PinyinLexicon?,
                  epoch: Stamp?, parent: Stamp?): PhraseEvidence {
            val language = wordLanguage(choice.schema.removePrefix("native:").takeIf { choice.schema.startsWith("native:") } ?: "pinyin")
            require(wordAllowed(language, word))
            if (language != "pinyin" || !dictionaryTerm(word)) {
                val raw = choice.code
                val actual = if (choice.prediction || choice.correction != null || raw.length !in 1..128) ""
                    else actualId(choice.schema, choice.dictionary, raw.lowercase())
                return PhraseEvidence(actual = actual)
            }
            val code = choice.code.takeIf { !choice.prediction && choice.correction == null &&
                it.length in 2..128 && it.all { c -> c in 'a'..'z' || c in '2'..'9' || technicalTerm(word) && c in '0'..'9' } }.orEmpty()
            val actual = if (code.isNotEmpty() && choice.schema.isNotBlank() && choice.dictionary.isNotBlank())
                actualId(choice.schema, choice.dictionary, code) else ""
            if (!isPhrase(word)) {
                val aliases = if (technicalTerm(word) || word.all { it in 'a'..'z' || it in 'A'..'Z' })
                    mapOf(0 to listOf(spellingId(word.lowercase()))) else emptyMap()
                return PhraseEvidence(actual = actual, spellings = aliases)
            }
            val cuts = sortedSetOf<Int>()
            val words = BreakIterator.getWordInstance(Locale.CHINESE).apply { setText(word) }
            var boundary = words.first()
            while (boundary != BreakIterator.DONE) {
                if (boundary in 2..word.length-2) cuts.add(boundary)
                boundary = words.next()
            }
            // The dictionary can split a longer ICU token, e.g. a compound with two known words.
            val readings = mutableListOf<String>()
            var start = 0
            var rest = code
            while (dictionary != null && start < word.length) {
                val part = (minOf(start+6, word.length) downTo start+1).firstNotNullOfOrNull { end ->
                    dictionary.reading(word.substring(start,end), rest)
                }
                if (part == null) {
                    readings.add("")
                    start++
                    continue
                }
                if (part.size >= 2 && start in 2..word.length-2) cuts.add(start)
                // A long lexical entry can itself end in two independently confirmed words.
                for (i in 2..part.size-2) {
                    val left = dictionary.reading(word.substring(start, start+i), rest)
                    val right = dictionary.reading(word.substring(start+i, start+part.size), "")
                    if (left == part.take(i) && right == part.drop(i)) cuts.add(start+i)
                }
                readings.addAll(part)
                start += part.size
                if (part.size >= 2 && start in 2..word.length-2) cuts.add(start)
                val full = part.joinToString("")
                rest = if (rest.startsWith(full)) rest.drop(full.length) else rest.drop(part.size)
            }
            val spellings = mutableMapOf<Int,List<String>>()
            for (cut in listOf(0) + cuts.toList().takeLast(2)) {
                val suffix = readings.drop(cut)
                if (suffix.isEmpty() || suffix.any { it.isEmpty() }) continue
                val full = suffix.joinToString("")
                val initials = suffix.joinToString("") { it.take(1) }
                spellings[cut] = listOf(spellingId(full), spellingId(initials)).distinct()
            }
            val prefixes = if (epoch == null) emptyList() else prefixKeys(context)
            return PhraseEvidence(epoch, prefixes, parent?.takeIf { prefixes.isNotEmpty() }, cuts.toList(), actual, spellings)
        }
    }
}

internal data class Recall(val text: String, val exact: Boolean, val count: Int, val used: Long = 0,
    val pinned: Boolean = false, val manual: Boolean = false, val importedCount: Int = 0,
    val nativeWord: NativeWord? = null) {
    fun established(now: Long) = exact && (pinned || importedCount >= 4 || count >= 4 && used > 0 && now - used in 0..(90L * 86400000))
    override fun toString() = "Recall(exact=$exact, count=$count)"
}

/** Derived solely from eligible receipts and recoverable terms. All access is serialized by LocalLearning. */
internal class PhraseMemory(var preferences: Preferences) {
    private class Source(val row: Receipt, val text: String) {
        val links = mutableListOf<Link>()
    }
    private class Link(val key: String, val word: String, val exact: Boolean, val owners: List<Source>)
    private val sources = linkedMapOf<Stamp, Source>()
    private val index = hashMapOf<String, LinkedHashSet<Link>>()
    private var links = 0
    var associations = 0
        private set

    private fun unlink(link: Link) {
        val bucket = index.getValue(link.key)
        bucket.remove(link)
        if (bucket.isEmpty()) index.remove(link.key)
        for (owner in link.owners) owner.links.remove(link)
        links--
        if (link.key.startsWith("n")) associations--
    }

    private fun remove(source: Source) {
        sources.remove(source.row.key)
        while (source.links.isNotEmpty()) unlink(source.links.last())
    }

    fun remove(key: Stamp) {
        sources[key]?.let(::remove)
    }

    fun add(row: Receipt, terms: Map<String,String>) {
        if (row.undo) {
            row.undoOf?.let { key ->
                val original = sources[key] ?: return
                if (original.row.word == row.word && original.row.time == row.time) remove(original)
            }
            return
        }
        if (row.language != "pinyin") return
        val evidence = row.memory ?: return
        val text = terms[row.word]?.takeIf(::isPhrase) ?: return
        if (row.key in sources || preferences.blocks(row.word)) return
        val source = Source(row, text)
        sources[row.key] = source
        val single = listOf(source)
        fun link(key: String, word: String, exact: Boolean, owners: List<Source>) {
            val bucket = index.getOrPut(key) { linkedSetOf() }
            val item = Link(key, word, exact, owners)
            bucket.add(item)
            for (owner in owners) owner.links.add(item)
            links++
            if (key.startsWith("n")) associations++
            // Very common prefixes must not make a single keypress scan all retained receipts.
            if (bucket.size > 64) unlink(bucket.first())
        }
        if (evidence.actual.isNotEmpty()) link("c"+evidence.actual,text,true,single)
        for ((cut,codes) in evidence.spellings) {
            if (cut > text.length - 2) continue
            for (code in codes) link("c"+code,text.drop(cut),cut == 0,single)
        }
        if (evidence.epoch == preferences.associationEpoch) {
            fun associate(keys: List<String>, word: String, owners: List<Source>) {
                if (word.length > 24) return
                for ((i,key) in keys.withIndex()) link("n"+key,word,i == keys.lastIndex,owners)
            }
            for (cut in evidence.cuts) if (cut <= text.length - 2)
                associate(prefixKeys(text.take(cut)), text.drop(cut), single)
            associate(evidence.prefixes, text, single)
            // Join only explicitly linked consecutive selections, never rows adjacent by time in a merged backup.
            var prior = evidence.parent
            var phrase = text
            var chain = single
            while (prior != null && chain.size < 8) {
                val before = sources[prior] ?: break
                val anchor = before.row.memory ?: break
                if (anchor.epoch != evidence.epoch || before.text.length + phrase.length > 24) break
                chain = chain + before
                phrase = before.text + phrase
                associate(anchor.prefixes, phrase, chain)
                prior = anchor.parent
            }
        }
        while (links > 100_000) remove(sources.values.first())
    }

    private fun matches(keys: List<String>, context: String, prefix: Boolean): List<Recall> {
        val found = mutableMapOf<String, Recall>()
        for ((level, key) in keys.withIndex()) {
            val bucket = index[key] ?: continue
            for ((text, events) in bucket.groupBy { it.word }) {
                val id = learningId(text)
                if (preferences.blocks(id) || id in preferences.removed && events.none {
                        it.owners.size == 1 && it.owners.first().row.word == id
                    }) continue
                val exact = events.any { it.exact } && (!prefix || context.length - level >= 4)
                if (prefix && ((!exact && events.size < 2) || context.endsWith(text))) continue
                val recall = Recall(text, exact, events.size)
                val old = found[text]
                if (old == null || exact && !old.exact || exact == old.exact && old.count < events.size)
                    found[text] = recall
            }
        }
        return found.values.sortedWith(compareByDescending<Recall> {
            preferences.decisions[learningId(it.text)]?.choice == Choice.Pin
        }.thenByDescending { it.exact }.thenByDescending { it.count }.thenByDescending { it.text.length }).take(16)
    }

    fun next(context: String): List<Recall> {
        val suffix = context.takeLast(32).takeLastWhile { it in '㐀'..'鿿' }
        if (suffix.length < 2) return emptyList()
        val keys = (suffix.length downTo 2).map { "n"+contextId(suffix.takeLast(it)) }
        return matches(keys, suffix, true)
    }

    fun lookup(schema: String, dictionary: String, raw: String, pinyin: String?): List<Recall> {
        val keys = buildList {
            if (schema.isNotBlank() && dictionary.isNotBlank()) add("c"+actualId(schema, dictionary, raw))
            if (!pinyin.isNullOrEmpty()) add("c"+spellingId(pinyin))
        }
        return matches(keys, "", false)
    }
}

internal fun Preferences.blocks(id: String) = when (decisions[id]?.choice) {
    Choice.Ignore, Choice.Delete -> true
    else -> false
}
