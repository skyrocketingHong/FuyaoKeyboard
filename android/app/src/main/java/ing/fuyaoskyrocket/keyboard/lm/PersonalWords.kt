// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.nativeime.Kana
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable

/** Dictionary identity follows the decoder. Layouts, locale overrides and profile copies share it. */
internal val wordLanguages = setOf("pinyin", "jyutping", "romaji", "english")

internal fun wordLanguage(method: String): String = when (method) {
    "flypy", "t9" -> "pinyin"
    else -> method.also { require(it in wordLanguages) }
}

internal fun wordDictionary(language: String) = when (language) {
    "pinyin" -> "native:zh-Hans" // Keep the deployed Mandarin index keys.
    else -> "native:$language"
}

internal fun wordId(language: String, text: String) =
    if (language == "pinyin") learningId(text) else learningId("$language\u0000$text")

internal fun wordAllowed(language: String, text: String): Boolean {
    if (text.length !in 1..32 || !safeContent(text) || text.all(Char::isDigit)) return false
    if (language == "pinyin" && technicalTerm(text)) return true
    return text.all {
        when (language) {
            "english" -> it in 'a'..'z' || it in 'A'..'Z' || it == '\''
            "romaji" -> it in '㐀'..'鿿' || it in 'ぁ'..'ゖ' || it in 'ァ'..'ヺ' || it == 'ー' || it == '々'
            "jyutping", "pinyin" -> it in '㐀'..'鿿' || it in 'a'..'z' || it in 'A'..'Z'
            else -> false
        }
    } && text.any(Char::isLetter)
}

private fun String.spelling() = lowercase().replace('ü','v').replace('’','\'').trim()
private fun String.joinSounds() = filterNot { it == ' ' || it == '\'' }
private fun String.hiragana() = map { if (it in 'ァ'..'ヶ') it - 0x60 else it }.joinToString("")

private fun validReading(language: String, reading: String): Boolean {
    if (reading.length !in 1..128 || reading != reading.spelling() || !reading.any(Char::isLetter)) return false
    return reading.all {
        it in 'a'..'z' || it == '\'' || it == ' ' ||
            (language == "jyutping" && it in '1'..'6') ||
            (language == "romaji" && (it == '-' || it == 'ー' || it in 'ぁ'..'ゖ' || it in 'ァ'..'ヶ'))
    }
}

private fun alias(method: String, code: String) = learningId("alias:$method:$code")

internal fun queryAliases(method: String, raw: String): Set<String> {
    val code = raw.spelling().replace(" ", "")
    return buildSet {
        add(alias(method, if (method == "english" || method == "romaji") code else code.joinSounds()))
        // Legacy imports retain only digests of the original full, Flypy and T9 codes.
        if (method == "pinyin" || method == "flypy" || method == "t9")
            add(learningId("native:$method:" + code.joinSounds()))
        if (method == "romaji") {
            val kana = Kana.convert(code)
            if (kana.offsets.last() == code.length) add(alias(method, kana.text))
        }
    }
}

/** Store only explicit user readings or readings supplied by a dictionary. Typed keys stay digests. */
@Serializable
internal data class WordDetail(
    val language: String, val readings: List<String>, val manual: Boolean, val derived: Boolean,
    val added: Long, val stamp: Stamp, val fixedCodes: Set<String> = emptySet(),
    val inDictionary: Boolean? = null,
    // A cumulative frequency has no event timestamps and is never added to actual selections.
    val frequency: Int = 0,
    val editedReadings: Boolean = false
) {
    fun validate() {
        stamp.validate()
        require(!editedReadings || manual)
        require(frequency >= 0 && (frequency == 0 || language == "pinyin"))
        require(fixedCodes.size <= 256 && fixedCodes.all(digest::matches))
        require(language in wordLanguages && !(manual && derived) && added in 0..System.currentTimeMillis() + 86400000L)
        require(readings.size <= 16 && readings.distinct() == readings && readings.all { validReading(language, it) })
    }

    /** Keep opaque aliases when adding another reading. Replacing readings is an explicit edit. */
    fun withReadings(values: List<String>, replace: Boolean, keys: Set<String>, revision: Stamp): WordDetail {
        val replaceKeys = replace && readings != values && readings.isNotEmpty()
        val sounds = if (replace) values else (readings + values).distinct()
        val keep = if (replaceKeys) emptySet() else fixedCodes + keys
        return copy(manual = true,derived = false,readings = sounds,fixedCodes = keep,
            editedReadings = true,stamp = revision).also { it.validate() }
    }

    /** Refresh the source on a real choice. Neither auto generation nor manual edits fake a selection. */
    fun usedAs(incoming: WordDetail): WordDetail {
        require(language == incoming.language)
        val source = incoming.inDictionary ?: inDictionary
        val sounds = if (manual || readings.size >= 16) readings else (readings + incoming.readings).distinct()
        if (source == inDictionary && sounds == readings) return this
        return copy(readings = sounds, inDictionary = source, stamp = incoming.stamp)
    }

    fun aliases(text: String): Set<String> = buildSet {
        addAll(fixedCodes)
        val codes = if (language == "english") readings + text.spelling() else readings
        for (reading in codes) {
            val full = reading.joinSounds()
            if (full.isEmpty()) continue
            when (language) {
                "pinyin" -> {
                    add(alias(language, full))
                    if (full.all { it in 'a'..'z' }) {
                        add(alias("t9", SpellingAdapter.digits(full)))
                        val parts = reading.split(' ', '\'').filter(String::isNotEmpty)
                        if (parts.size == text.length) {
                            val keys = parts.mapNotNull { SpellingAdapter.flyKey(it) }
                            if (keys.size == parts.size) add(alias("flypy", keys.joinToString("")))
                        }
                    }
                }
                "jyutping" -> {
                    add(alias(language, full))
                    add(alias(language, full.filterNot(Char::isDigit)))
                }
                "romaji" -> addAll(queryAliases(language, reading.hiragana()))
                "english" -> add(alias(language, reading.replace(" ", "")))
            }
        }
    }

    override fun toString() = "WordDetail(language=$language, manual=$manual, derived=$derived)"

    companion object {
        fun learned(row: Receipt) = learned(row.language,null,row.derived,row.time,row.key)

        fun learned(language: String, reading: String?, generated: Boolean, time: Long, key: Stamp,
                    inDictionary: Boolean? = null): WordDetail {
            val value = reading?.spelling()?.takeIf { validReading(language,it) }
            return WordDetail(language, listOfNotNull(value), false, generated, time, key, inDictionary = inDictionary)
        }
    }
}

/** Compute each search key once per filter change. No search text is persisted. */
internal class PersonalWordQuery(query: String) {
    val text = query.trim()
    private val raw = text.spelling().replace(" ","")
    private val kana by lazy { Kana.convert(raw).takeIf { it.offsets.last() == raw.length }?.text }
    private val keys = mutableMapOf<String,Set<String>>()

    fun matches(language: String, codes: Set<String>, readings: List<String>, word: String): Boolean {
        if (text.isEmpty() || word.contains(text,ignoreCase = true)) return true
        if (raw.length !in 1..128) return false
        if (codes.isNotEmpty()) {
            val lookup = keys.getOrPut(language) {
                val methods = if (language == "pinyin") listOf("pinyin","flypy","t9") else listOf(language)
                buildSet {
                    for (method in methods) {
                        add(actualId("native:$method",wordDictionary(language),raw))
                        addAll(queryAliases(method,raw))
                    }
                }
            }
            if (lookup.any { it in codes }) return true
        }
        return readings.any { reading ->
            val full = reading.joinSounds()
            when {
                reading.contains(text,ignoreCase = true) || full.contains(raw) -> true
                language == "romaji" -> reading.hiragana() == kana
                language == "jyutping" -> full.filterNot(Char::isDigit) == raw
                language != "pinyin" || full.any { it !in 'a'..'z' } -> false
                raw.first().isDigit() -> SpellingAdapter.digits(full) == raw
                raw.length == word.length * 2 -> {
                    val sounds = reading.split(' ', '\'').filter(String::isNotEmpty)
                    sounds.size == word.length && sounds.withIndex().all { (i, part) ->
                        SpellingAdapter.flyKey(part) == raw.substring(i * 2, i * 2 + 2)
                    }
                }
                else -> false
            }
        }
    }
}

internal class PersonalWord(
    val id: String, val text: String, private val detail: WordDetail, val count: Long,
    val lastUsed: Long, val choice: Choice, private val codes: Set<String>
) {
    val readings get() = detail.readings
    val manual get() = detail.manual
    val inDictionary get() = detail.inDictionary.takeIf { count > 0 }
    val derived get() = detail.derived
    val added get() = detail.added
    fun matches(query: String) = matches(PersonalWordQuery(query))
    fun matches(query: PersonalWordQuery) = query.matches(detail.language,if (manual) detail.fixedCodes else codes + detail.fixedCodes,readings,text)
}

internal enum class WordClear { Usage, Automatic, All }

/** The IME, settings and training all use the same serialized writer and deletion barriers. */
internal object PersonalWords {
    val pendingNew = MutableStateFlow<Pair<String,String>?>(null)
    val pendingEdit = MutableStateFlow<Pair<String,String>?>(null)
    suspend fun count(language: String) = LocalLearning.count(language)
    suspend fun list(language: String) = LocalLearning.words(language)
    suspend fun save(language: String, text: String, readings: List<String>, previous: String? = null) {
        val word = text.trim()
        require(language in wordLanguages && wordAllowed(language, word))
        val normalized = readings.map { it.spelling() }.filter(String::isNotEmpty).distinct()
        LocalLearning.saveWord(language, word, normalized, previous)
    }

    suspend fun choose(ids: Set<String>, choice: Choice) = LocalLearning.changeWords(ids, choice)
    suspend fun clear(language: String?, mode: WordClear) = LocalLearning.clearWords(language, mode)
}
