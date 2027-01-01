// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import java.util.UUID
import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.ln1p

internal val digest = Regex("[a-f0-9]{24}")
private val sourceId = Regex("[a-f0-9]{32}")
internal fun newSource() = UUID.randomUUID().toString().replace("-", "")

@Serializable internal data class Stamp(val number: Long = 0, val source: String = "") : Comparable<Stamp> {
    override fun compareTo(other: Stamp) = compareValuesBy(this, other, Stamp::number, Stamp::source)
    fun validate() = require(this == Stamp() || number in 1..Long.MAX_VALUE/2 && sourceId.matches(source))
}

@Serializable internal enum class Choice { Normal, Pin, Ignore, Delete }
@Serializable internal data class Decision(val stamp: Stamp, val choice: Choice)
@Serializable internal data class Receipt(
    val key: Stamp, val time: Long, val word: String, val context: String = "",
    val rival: String = "", val position: Int = 0, val offered: Boolean = false,
    val accepted: Boolean = false, val pattern: String = "", val mixed: String = "",
    val code: String = "", val hit: Boolean = false, val undo: Boolean = false,
    val memory: PhraseEvidence? = null, val undoOf: Stamp? = null,
    val prediction: Boolean? = null, val partial: Boolean = false,
    val derived: Boolean = false, val retained: Stamp? = null,
    val personalOffered: Boolean = false, val personalPicked: Boolean = false,
    val language: String = "pinyin"
) {
    fun validate() {
        require(language in wordLanguages)
        if (derived || retained != null) require(position == 0 && rival.isEmpty() && !undo && !offered && !accepted)
        retained?.let { it.validate(); require(!derived && it.source == key.source && it < key && memory == null) }
        require(!personalPicked || personalOffered && position > 0)
        require(!partial || undo && undoOf != null)
        key.validate()
        require(key.number > 0 && time in 1..(System.currentTimeMillis() + 86400000L))
        require(digest.matches(word) && position in 0..1_000_000)
        require(listOf(context, rival, pattern, code).all { it.isEmpty() || digest.matches(it) })
        memory?.let {
            require(position > 0 || derived)
            it.validate(key)
        }
        undoOf?.let {
            it.validate()
            require(undo && it.source == key.source && it < key)
        }
        require(mixed.isEmpty() || mixed.length == 48 && mixed.all { it in "0123456789abcdef" })
    }
}

/** Lamport revisions for deletion barriers. An old peer cannot restore a forgotten word. */
@Serializable internal data class Preferences(
    val cleared: Stamp = Stamp(),
    val decisions: Map<String, Decision> = emptyMap(),
    val removed: Map<String, Stamp> = emptyMap(),
    val legacy: Map<String, Int> = emptyMap(),
    val associationEpoch: Stamp = Stamp(),
    // A removed word has no recoverable text. Keep its language for scoped restores.
    val languages: Map<String, String> = emptyMap(),
    val resets: Map<String, Stamp> = emptyMap()
) {
    fun language(id: String) = languages[id] ?: "pinyin"
    fun reset(language: String) = if (language == "pinyin") cleared else resets[language] ?: Stamp()

    fun select(langs: Set<String>): Preferences = copy(
        cleared = if ("pinyin" in langs) cleared else Stamp(),
        decisions = decisions.filterKeys { language(it) in langs },
        removed = removed.filterKeys { language(it) in langs },
        legacy = if ("pinyin" in langs) legacy else emptyMap(),
        associationEpoch = if ("pinyin" in langs) associationEpoch else Stamp(),
        languages = languages.filterValues { it in langs },
        resets = resets.filterKeys { it in langs }
    )

    fun resetLanguages(langs: Set<String>, stamp: Stamp): Preferences {
        val other = select(wordLanguages - langs)
        return other.copy(cleared = if ("pinyin" in langs) stamp else cleared,
            resets = other.resets + (langs - "pinyin").associateWith { stamp })
    }

    fun validate() {
        require(languages.all { (id, lang) -> lang in wordLanguages && lang != "pinyin" && (id in decisions || id in removed) })
        require(resets.keys.all { it in wordLanguages && it != "pinyin" })
        resets.values.forEach { it.validate() }
        cleared.validate()
        associationEpoch.validate()
        require(decisions.size <= 100000 && removed.size <= 100000 && legacy.size <= 2048)
        decisions.forEach { (word, rule) -> require(digest.matches(word)); rule.stamp.validate() }
        removed.forEach { (word, stamp) -> require(digest.matches(word)); stamp.validate() }
        legacy.forEach { (key, n) ->
            require(key.length in setOf(24,48) && key.all { it in "0123456789abcdef" } && n in 1..100)
        }
    }

    fun merge(peer: Preferences): Preferences {
        val sources = listOf(this, peer).map { origin ->
            origin.select(wordLanguages.filterTo(mutableSetOf()) { lang ->
                origin.reset(lang) == maxOf(reset(lang), peer.reset(lang))
            })
        }
        val latest = mutableMapOf<String, Decision>()
        val barriers = mutableMapOf<String, Stamp>()
        val old = mutableMapOf<String, Int>()
        val scopes = mutableMapOf<String, String>()
        for (source in sources) {
            for ((k, v) in source.decisions) if (v.stamp > (latest[k]?.stamp ?: Stamp())) latest[k] = v
            for ((k, v) in source.removed) barriers[k] = maxOf(v, barriers[k] ?: Stamp())
            for ((k, n) in source.legacy) old[k] = maxOf(n, old[k] ?: 0)
            for ((k, lang) in source.languages) require(scopes.put(k, lang)?.let { it == lang } != false)
        }
        old.keys.removeAll { it.take(24) in barriers }
        return Preferences(maxOf(cleared, peer.cleared), latest, barriers, old,
            sources.maxOf { it.associationEpoch }, scopes, sources.first().resets + sources.last().resets)
            .also { it.validate() }
    }

    fun change(word: String, rule: Choice, stamp: Stamp, language: String = language(word)): Preferences {
        require(digest.matches(word))
        val erase = rule == Choice.Delete || rule == Choice.Ignore
        return copy(languages = if (language == "pinyin") languages else languages + (word to language),
            decisions = decisions + (word to Decision(stamp, rule)),
            removed = if (erase) removed + (word to stamp) else removed,
            legacy = if (erase) legacy.filterKeys { !it.startsWith(word) } else legacy)
    }
}

@Serializable internal data class Ledger(
    val preferences: Preferences = Preferences(),
    val receipts: List<Receipt> = emptyList()
) {
    fun withoutAssociations(epoch: Stamp, legacyOnly: Boolean = false): Ledger {
        val clean = preferences.copy(associationEpoch = epoch, legacy = preferences.legacy.filterKeys { it.length == 24 })
        return Ledger(clean, receipts.map { r ->
            if (legacyOnly && (r.prediction != null || r.memory?.epoch == epoch)) return@map r
            // Older rows did not distinguish a next-word key from a spelling key.
            val typed = r.prediction == false || !r.memory?.actual.isNullOrEmpty()
            r.copy(context = "", mixed = "", code = if (typed) r.code else "",
                memory = r.memory?.copy(epoch = null, prefixes = emptyList(), parent = null))
        })
    }

    fun merge(peer: Ledger): Ledger {
        peer.preferences.validate()
        require(peer.receipts.size <= LIMIT)
        peer.receipts.forEach { it.validate() }
        val epoch = maxOf(preferences.associationEpoch, peer.preferences.associationEpoch)
        if (preferences.cleared == peer.preferences.cleared && preferences.associationEpoch != peer.preferences.associationEpoch) {
            fun Ledger.align() = if (preferences.associationEpoch == epoch) this else withoutAssociations(epoch)
            return align().merge(peer.align())
        }
        val prefs = preferences.merge(peer.preferences)
        val unique = mutableMapOf<Stamp, Receipt>()
        for (data in listOf(this, peer)) {
            val normalized = if (epoch == Stamp()) data else data.withoutAssociations(prefs.associationEpoch, legacyOnly = true)
            for (r in normalized.receipts) {
                if (data.preferences.reset(r.language) != prefs.reset(r.language) ||
                    data.preferences.removed[r.word] != prefs.removed[r.word] ||
                    r.rival in prefs.removed && data.preferences.removed[r.rival] != prefs.removed[r.rival] ||
                    prefs.decisions[r.word]?.choice == Choice.Ignore) continue
                require(unique.put(r.key, r)?.let { it == r } != false)
            }
        }
        return Ledger(prefs, unique.values.sortedBy { it.key }.takeLast(LIMIT))
    }
    companion object { const val LIMIT = 30000 }
}

internal class PersonalScores(var preferences: Preferences) {
    private val frequencies = HashMap<String, Double>()
    private val recent = HashMap<String, Long>()
    private val byContext = HashMap<String,MutableMap<String,Int>>()
    fun endings(key: String) = byContext[key].orEmpty()
    private fun addEnding(key: String, delta: Int) {
        val context = key.takeLast(24)
        val bucket = byContext.getOrPut(context) { mutableMapOf() }
        val count = (bucket[key] ?: 0) + delta
        if (count == 0) bucket.remove(key) else bucket[key] = count
        if (bucket.isEmpty()) byContext.remove(context)
    }
    init {
        preferences.legacy.forEach { (k, n) ->
            frequencies[k] = n.toDouble()
            if (k.length == 48) addEnding(k,n)
        }
    }
    fun add(r: Receipt) = applyReceipt(r, 1)
    fun remove(r: Receipt) = applyReceipt(r, -1)

    private fun applyReceipt(r: Receipt, direction: Int) {
        if (r.retained != null) {
            val key = "s" + r.word
            val n = (frequencies[key] ?: 0.0) + direction
            if (n == 0.0) { frequencies.remove(key); recent.remove(key) }
            else { frequencies[key] = n; if (direction > 0) recent[key] = r.time }
            return
        }
        val weight = if (r.partial) -1.0 else if (r.undo) -2.0 else 1.0
        fun update(k: String, delta: Double) {
            val next = (frequencies[k] ?: 0.0) + direction * delta
            if (next == 0.0) {
                frequencies.remove(k)
                recent.remove(k)
            } else {
                frequencies[k] = next
                if (direction > 0) recent[k] = maxOf(recent[k] ?: 0L, r.time)
            }
        }
        update(r.word, weight)
        if (r.context.isNotEmpty()) update(r.word + r.context, weight)
        if (r.code.isNotEmpty()) update(r.word + r.code, weight)
        if (r.mixed.isNotEmpty()) addEnding(r.mixed,direction * weight.toInt())
        if (r.pattern.isNotEmpty()) update("p" + r.pattern, if (r.accepted) weight else if (r.undo) 0.25 else -0.25)
    }
    fun count(id: String) = frequencies[id]?.toInt() ?: 0
    private fun value(id: String): Double {
        val n = frequencies[id] ?: return 0.0
        val age = recent[id]?.let { (System.currentTimeMillis() - it).coerceAtLeast(0L) } ?: 0L
        return kotlin.math.sign(n) * ln1p(kotlin.math.abs(n)) * exp(-age / (45.0 * 86400000))
    }
    fun code(id: String, code: String) = if (code.isBlank()) 0.0 else 0.3 * value(id + code)
    fun correction(pattern: String) = value("p" + learningId(pattern)).coerceIn(-2.0, 2.0)
    fun bonus(id: String, ctx: String, history: Int, model: PersonalModel?, key: String = "", trained: Double = 0.0): Double {
        when (preferences.decisions[id]?.choice) {
            Choice.Pin -> return 20.0
            Choice.Ignore, Choice.Delete -> return 0.0
            else -> Unit
        }
        val global = maxOf(if (id !in preferences.removed) ln1p(history.toDouble()) else 0.0,
            value(id).coerceAtLeast(0.0), trained)
        return 0.12 * value("s" + id).coerceIn(0.0,2.0) + 0.18 * global + 0.18 * value(id).coerceAtMost(0.0) +
            (if (ctx.isEmpty()) 0.0 else 0.5 * value(id + ctx)) + (model?.score(id, ctx, key) ?: 0.0)
    }
}
