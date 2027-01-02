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

internal fun alias(method: String, code: String) = learningId("alias:$method:$code")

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

/** Imported spellings remain independent of user edits. Some v1 backups contain only digests. */
@Serializable
internal data class RimeReadings(
    val readings: List<String>, val codes: Set<String> = emptySet(), val enabled: Boolean = true
) {
    fun validate() {
        require(readings.size <= 16 && readings == readings.distinct() && readings.all { validReading("pinyin", it) })
        require(codes.size <= 256 && codes.all(digest::matches))
    }

    fun merge(other: RimeReadings) = RimeReadings(
        (readings + other.readings).distinct().sorted(), (codes + other.codes).toSortedSet(), enabled || other.enabled
    ).also { it.validate() }

    override fun toString() = "RimeReadings(enabled=$enabled)"
}

/** Store only explicit user readings or readings supplied by a dictionary. Typed keys stay digests. */
@Serializable
internal data class WordDetail(
    val language: String, val readings: List<String>, val manual: Boolean, val derived: Boolean,
    val added: Long, val stamp: Stamp, val fixedCodes: Set<String> = emptySet(),
    val inDictionary: Boolean? = null,
    // A cumulative frequency has no event timestamps and is never added to actual selections.
    val frequency: Int = 0,
    val editedReadings: Boolean = false,
    val rime: RimeReadings? = null,
    val review: Boolean = false,
    // An explicit removal from the personal dictionary must survive a merge with older history.
    val personalRevision: Stamp? = null
) {
    val preserved get() = manual || review
    val allReadings get() = (readings + rime?.readings.orEmpty()).distinct()
    val sources get() = (if (derived) GENERATED else 0) or (if (review) REVIEW else 0) or
        (if (rime == null) 0 else if (rime.enabled) IMPORT else DISABLED_IMPORT)

    /** Old manual saves always wrote a decision. A reset could remove it, and a pin could add
     * one independently. Keep ambiguous spellings for review without counting them as manual. */
    fun migrate(id: String, prefs: Preferences): WordDetail {
        if (rime != null || language != "pinyin" || editedReadings || review || personalRevision != null) {
            return if (frequency > 0 && rime == null && editedReadings)
                copy(rime = RimeReadings(readings, fixedCodes)) else this
        }
        if (frequency == 0) {
            return if (manual && prefs.cleared != Stamp() && id !in prefs.decisions)
                copy(manual = false, review = true) else this
        }
        val ambiguous = manual && (id in prefs.decisions || prefs.cleared != Stamp())
        return copy(manual = false, review = ambiguous, rime = RimeReadings(readings, fixedCodes, manual),
            readings = if (ambiguous) readings else emptyList(), fixedCodes = if (ambiguous) fixedCodes else emptySet())
    }

    fun withoutHistory(revision: Stamp) = copy(
        frequency = 0, derived = false, inDictionary = null, rime = null, stamp = revision
    )

    fun withoutPersonal(revision: Stamp) = copy(
        manual = false, editedReadings = false, review = false, personalRevision = revision,
        readings = emptyList(), fixedCodes = emptySet(), stamp = revision
    )

    fun validate() {
        stamp.validate()
        personalRevision?.validate()
        require(!review || !manual)
        require(!editedReadings || manual)
        rime?.let { require(language == "pinyin"); it.validate() }
        require(frequency >= 0 && (frequency == 0 || language == "pinyin"))
        require(fixedCodes.size <= 256 && fixedCodes.all(digest::matches))
        require(language in wordLanguages && added in 0..System.currentTimeMillis() + 86400000L)
        require(readings.size <= 16 && readings.distinct() == readings && readings.all { validReading(language, it) })
    }

    /** Keep opaque aliases when adding another reading. Replacing readings is an explicit edit. */
    fun withReadings(values: List<String>, replace: Boolean, keys: Set<String>, revision: Stamp): WordDetail {
        val replaceKeys = replace && readings != values && readings.isNotEmpty()
        val sounds = if (replace) values else (readings + values).distinct()
        val keep = if (replaceKeys) emptySet() else fixedCodes + keys
        return copy(manual = true,review = false,readings = sounds,fixedCodes = keep,
            editedReadings = true,stamp = revision,personalRevision = revision).also { it.validate() }
    }

    /** Refresh the source on a real choice. Neither auto generation nor manual edits fake a selection. */
    fun usedAs(incoming: WordDetail): WordDetail {
        require(language == incoming.language)
        val source = incoming.inDictionary ?: inDictionary
        val sounds = if (preserved || readings.size >= 16) readings else (readings + incoming.readings).distinct()
        val generated = derived || incoming.derived
        if (source == inDictionary && sounds == readings && generated == derived) return this
        return copy(readings = sounds, inDictionary = source, derived = generated, stamp = incoming.stamp)
    }

    fun aliases(text: String): Set<String> = buildSet {
        addAll(fixedCodes)
        val imported = rime?.takeIf { it.enabled }
        addAll(imported?.codes.orEmpty())
        val codes = if (language == "english") readings + text.spelling() else readings + imported?.readings.orEmpty()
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

    /** A saved pronunciation takes precedence only on its own keys. For mixed-source words,
     * opaque keys retained from usage still recall the word, but do not prove a manual reading. */
    fun historyAliases(text: String, all: Set<String>): Set<String> {
        if (!manual || rime?.enabled != true) return emptySet()
        return all - copy(rime = null, fixedCodes = emptySet()).aliases(text)
    }

    override fun toString() = "WordDetail(language=$language, manual=$manual, derived=$derived)"

    companion object {
        const val GENERATED = 1
        const val IMPORT = 2
        const val DISABLED_IMPORT = 4
        const val REVIEW = 8
        const val IMPORTS = IMPORT or DISABLED_IMPORT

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
    val readings get() = if (detail.preserved) detail.readings else detail.allReadings
    val historyReadings get() = detail.allReadings
    val review get() = detail.review
    val imported get() = detail.rime != null
    val preferenceOnly get() = !detail.preserved && !imported && !derived && count == 0L &&
        (choice == Choice.Pin || choice == Choice.Ignore)
    val manual get() = detail.manual
    val inDictionary get() = detail.inDictionary.takeIf { count > 0 }
    val derived get() = detail.derived
    val added get() = detail.added
    fun matches(query: String) = matches(PersonalWordQuery(query))
    fun matches(query: PersonalWordQuery) = query.matches(detail.language,
        (if (manual) emptySet() else codes) + detail.fixedCodes + detail.rime?.codes.orEmpty(),historyReadings,text)
}

internal data class WordScope(val language: String, val manual: Boolean, val sources: Int, val selected: Boolean) {
    val preserved get() = manual || sources and WordDetail.REVIEW != 0
    val imported get() = sources and WordDetail.IMPORTS != 0
    val history get() = imported || selected || sources and WordDetail.GENERATED != 0

    fun keep(mode: WordClear, choice: Choice?) = preserved || choice == Choice.Ignore ||
        mode != WordClear.All && (imported || choice == Choice.Pin)
}

internal enum class WordClear { Usage, Automatic, All }

/** The IME, settings and training all use the same serialized writer and deletion barriers. */
internal object PersonalWords {
    val pendingNew = MutableStateFlow<Pair<String,String>?>(null)
    val pendingEdit = MutableStateFlow<Pair<String,String>?>(null)
    suspend fun count(language: String) = LocalLearning.count(language)
    suspend fun list(language: String, history: Boolean = false) = LocalLearning.words(language,history)
    suspend fun save(language: String, text: String, readings: List<String>, previous: String? = null) {
        val word = text.trim()
        require(language in wordLanguages && wordAllowed(language, word))
        val normalized = readings.map { it.spelling() }.filter(String::isNotEmpty).distinct()
        LocalLearning.saveWord(language, word, normalized, previous)
    }

    suspend fun choose(ids: Set<String>, choice: Choice) = LocalLearning.changeWords(ids, choice)
    suspend fun delete(ids: Set<String>, history: Boolean) = LocalLearning.changeWords(ids,Choice.Delete,history = history)
    suspend fun clear(language: String?, mode: WordClear) = LocalLearning.clearWords(language, mode)
}
