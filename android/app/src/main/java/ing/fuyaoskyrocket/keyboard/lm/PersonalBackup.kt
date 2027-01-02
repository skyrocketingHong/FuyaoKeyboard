// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln1p

/** Pairwise model evidence is scoped to native Mandarin, including its deletion barriers. */
private fun Ledger.rankingHistory() = Ledger(preferences.select(setOf("pinyin")),
    receipts.filter { it.language == "pinyin" })

/** Run only after authenticating the original packet. A v2 dictionary may have its rows
 * in a separate learning part. The v3 marker prevents a second correction during sync. */
internal fun PersonalBackup.upgradeUses(rows: List<Receipt> = ledger.receipts): PersonalBackup =
    if (format == 2) copy(format = 3, language = null, uses = uses.withoutGenerated(rows)) else this

/** Only an older archive can carry a separate import category. Merge it before the single
 * database commit so a failed restore never leaves a partially migrated vocabulary. */
internal fun PersonalBackup.absorb(
    batch: ImportedHistory, stamp: Stamp, now: Long, origin: Preferences = Preferences()
): PersonalBackup {
    val words = terms.toMutableMap()
    val metadata = details.toMutableMap()
    val revision = maxOf(stamp.number, details.values.maxOfOrNull { it.stamp.number } ?: 0,
        ledger.receipts.maxOfOrNull { it.key.number } ?: 0) + 1
    batch.apply(ledger.preferences,stamp.copy(number = revision),now,enabled = true,
        previous = metadata::get, exists = words::containsKey, put = { entry,detail ->
            words[entry.id] = entry.word
            metadata[entry.id] = detail
        }, count = { words.size }, progress = {}, origin = origin)
    return copy(format = 3, language = null, terms = words, details = metadata)
}

/** Preserve independent automatic readings. An explicit edit replaces the entire set. */
private fun WordDetail.mergeReadings(other: WordDetail): WordDetail {
    if (this == other) return this
    require(language == other.language)
    val imported = if (rime != null && other.rime != null) rime.merge(other.rime) else rime ?: other.rime
    val floor = maxOf(frequency, other.frequency)
    val latest = if (stamp > other.stamp) this else other
    // An import may be newer than the last manual edit. Compare the user revisions separately.
    val left = personalRevision ?: if (preserved) stamp else Stamp()
    val right = other.personalRevision ?: if (other.preserved) other.stamp else Stamp()
    val owner = when {
        left > right -> this
        right > left -> other
        else -> latest
    }
    if (owner.preserved || owner.personalRevision != null && preserved != other.preserved) {
        return owner.copy(frequency = floor, rime = imported, derived = derived || other.derived,
            inDictionary = latest.inDictionary ?: owner.inDictionary)
    }
    return latest.copy(
        frequency = floor, rime = imported, derived = derived || other.derived,
        personalRevision = owner.personalRevision,
        added = if (added == 0L || other.added == 0L) maxOf(added, other.added) else minOf(added, other.added),
        readings = (readings + other.readings).distinct().sorted(),
        fixedCodes = (fixedCodes + other.fixedCodes).toSortedSet()
    ).also { it.validate() }
}

/** Withdraw only superseded frequency evidence. Loading one language cannot clear another's model. */
internal fun PersonalBackup.invalidatedWords(next: Ledger, words: Set<String>, counters: List<WordUse>): Set<String>? {
    if (wordLanguages.all { ledger.preferences.reset(it) != next.preferences.reset(it) }) return null
    val removed = terms.keys.minus(words).toMutableSet()
    for ((id, detail) in details) if (detail.frequency > 0 &&
        (ledger.preferences.reset(detail.language) != next.preferences.reset(detail.language) ||
            ledger.preferences.removed[id] != next.preferences.removed[id])) removed.add(id)
    val remaining = next.receipts.mapTo(hashSetOf()) { it.key }
    for (row in ledger.receipts) if (row.key !in remaining) removed.add(row.word)
    val retainedUndos = ledger.receipts.filter { it.undo }.mapTo(hashSetOf()) { it.key }
    for (row in next.receipts) if (row.undo && row.key !in retainedUndos) removed.add(row.word)
    val counts = counters.asSequence().filter { it.code.isEmpty() }.associate { it.identity to it.count }
    for (use in uses) if (use.code.isEmpty() && (counts[use.identity] ?: 0L) < use.count) removed.add(use.word)
    return removed
}

@Serializable internal data class PersonalBackup(
    val format: Int,
    val ledger: Ledger,
    val terms: Map<String, String>,
    val versions: List<PersonalModel>,
    val language: String? = null,
    // Only the encrypted exchange format carries networks. Database metadata stays separate.
    val networks: Map<Long, PersonalNetwork> = emptyMap(),
    val activeVersion: Long? = null,
    val uses: List<WordUse> = emptyList(),
    val details: Map<String, WordDetail> = emptyMap()
) {
    fun selectLanguages(languages: Set<String>): PersonalBackup {
        require(languages.isNotEmpty() && wordLanguages.containsAll(languages))
        val filtered = terms.filterKeys { (details[it]?.language ?: "pinyin") in languages }
        return copy(format = 3, language = null,
            ledger = Ledger(ledger.preferences.select(languages), ledger.receipts.filter { it.language in languages }),
            terms = filtered, details = details.filterKeys { it in filtered }, uses = uses.filter { it.word in filtered },
            versions = emptyList(), networks = emptyMap(), activeVersion = null)
    }

    fun mergeDetails(other: PersonalBackup, prefs: Preferences, ids: Set<String>): Map<String,WordDetail> {
        val result = mutableMapOf<String,WordDetail>()
        for (packet in listOf(this, other)) {
            val origin = packet.ledger.preferences
            for ((id, value) in packet.details) {
                if (id !in ids || origin.reset(value.language) != prefs.reset(value.language) ||
                    origin.removed[id] != prefs.removed[id]) continue
                // Do not rewrite the authenticated packet until its original content is verified.
                val old = result[id]
                result[id] = if (old == null || old == value) value else
                    old.migrate(id,ledger.preferences).mergeReadings(value.migrate(id,origin))
            }
        }
        return result.toSortedMap()
    }

    // An independently restorable association needs its original receipt and its encrypted word.
    // Preserve the original stamp so importing this alongside Learning does not count a choice twice.
    fun associations(): PersonalBackup {
        val links = ledger.receipts.filter { it.memory?.epoch == ledger.preferences.associationEpoch }
        val needed = links.mapNotNullTo(hashSetOf()) { it.memory?.parent }
        links.mapTo(needed) { it.key }
        val rows = ledger.receipts.filter { it.key in needed || it.undoOf in needed }
        val ids = rows.mapTo(hashSetOf()) { it.word }
        return copy(ledger = ledger.copy(receipts = rows), terms = terms.filterKeys { it in ids },
            details = details.filterKeys { it in ids }, uses = emptyList(), versions = emptyList(),
            networks = emptyMap(), activeVersion = null)
    }

    internal fun portable(): PersonalBackup {
        val adapters = versions.mapNotNull { model ->
            if (model.format == 2) model.version to requireNotNull(model.network) else null
        }.toMap()
        return copy(networks = adapters)
    }

    fun encode(): ByteArray = Json.encodeToString(portable()).encodeToByteArray()

    companion object {
        fun decode(bytes: ByteArray): PersonalBackup {
            require(bytes.size in 1..(32 shl 20))
            return validate(Json.decodeFromString<PersonalBackup>(bytes.decodeToString(throwOnInvalidSequence = true)))
        }

        internal fun validate(data: PersonalBackup): PersonalBackup {
            require((data.format == 1 && data.language == null || data.format == 2 && data.language == "zh-Hans" || data.format == 3 && data.language == null) && data.versions.size <= 5)
            if (data.format != 3) require(data.details.isEmpty() && data.ledger.receipts.all { it.language == "pinyin" } &&
                data.ledger.preferences.languages.isEmpty() && data.ledger.preferences.resets.isEmpty())
            require(data.details.keys.all { it in data.terms })
            data.terms.forEach { (id, word) ->
                val meta = data.details[id]
                meta?.validate()
                val lang = meta?.language ?: "pinyin"
                require((if (meta == null) dictionaryTerm(word) else wordAllowed(lang, word)) && wordId(lang, word) == id)
                val prefs = data.ledger.preferences
                if (id in prefs.decisions || id in prefs.removed) require(prefs.language(id) == lang)
            }
            val seen = hashSetOf<Triple<String,String,String>>()
            for (entry in data.uses) {
                entry.validate()
                require(entry.word in data.terms && seen.add(entry.identity))
            }
            data.ledger.preferences.validate()
            require(data.ledger.receipts.size <= Ledger.LIMIT)
            val events = data.ledger.receipts.associateBy { it.key }
            require(events.size == data.ledger.receipts.size)
            val prefs = data.ledger.preferences
            // Split backups and the rolling receipt window can omit an owner. Every available
            // reference must still agree with its language and, for reversals, the exact word.
            fun checkScope(id: String, language: String) {
                if (id in data.terms) require((data.details[id]?.language ?: "pinyin") == language)
                if (id in prefs.decisions || id in prefs.removed) require(prefs.language(id) == language)
            }
            for (row in data.ledger.receipts) {
                row.validate()
                checkScope(row.word, row.language)
                if (row.rival.isNotEmpty()) checkScope(row.rival, row.language)
                (row.undoOf ?: row.retained)?.let(events::get)?.let {
                    require(it.language == row.language && it.word == row.word)
                }
                row.memory?.parent?.let(events::get)?.let { require(it.language == row.language) }
            }
            require(data.versions.distinctBy { it.version }.size == data.versions.size)
            require(data.activeVersion == null || data.versions.any { it.version == data.activeVersion })
            require(data.networks.keys == data.versions.filter { it.format == 2 }.map { it.version }.toSet())
            require(data.format != 1 || data.networks.isEmpty())
            return data.copy(versions = data.versions.map { it.copy(network = data.networks[it.version]) })
        }
    }

    /** Filter each source before combining. A re-learned digest does not grant
     * permission to recover plaintext from a forgotten generation. */
    fun mergedTerms(local: Ledger, words: Map<String, String>, merged: Ledger, localDetails: Map<String, WordDetail> = emptyMap()): Map<String, String> {
        val prefs = merged.preferences
        val result = sortedMapOf<String, String>()
        for ((origin, entries, metadata) in listOf(Triple(local.preferences, words, localDetails),
                Triple(ledger.preferences, terms, details))) {
            for ((id, text) in entries) {
                // Vocabulary can legitimately arrive on its own, without a retained training row.
                val language = metadata[id]?.language ?: "pinyin"
                if (origin.reset(language) != prefs.reset(language)) continue
                if (origin.removed[id] != prefs.removed[id] || prefs.decisions[id]?.choice == Choice.Delete) continue
                val prior = result.put(id, text)
                require(prior == null || prior == text)
            }
        }
        return result
    }

    /** A remote model may only be restored against its original examples. Mixed
     * sources or incompatible formats require a local fit. Never combine weights. */
    fun compatibleVersions(merged: Ledger): List<PersonalModel> {
        if (versions.isEmpty()) return emptyList()
        val history = ledger.rankingHistory()
        if (merged !== ledger && merged.rankingHistory() != history) return emptyList()
        val pairs = personalPairs(history.receipts)
        return versions.filter { model ->
            if (model.features !in 1..2 || listOf(model.baseHash, model.vocabularyHash, model.evidenceHash)
                    .any { it.isNotEmpty() && !it.matches(Regex("[0-9a-f]{64}")) }) return@filter false
            if (model.format !in 1..2 || !model.passed || model.version !in 1..(System.currentTimeMillis() + 86400000L) ||
                model.weights.size > 18000 || model.millis < 0 || model.samples !in (MIN_PAIRS - validationPairs(MIN_PAIRS))..pairs.size ||
                model.validation !in 4..(pairs.size - model.samples)) return@filter false
            if (listOfNotNull(model.correctBefore,model.correctAfter).any { it !in 0..model.validation }) return@filter false
            val total = model.samples + model.validation
            if (total < MIN_PAIRS || validationPairs(total) != model.validation) return@filter false
            if ((model.features == 2 || model.evidenceHash.isNotEmpty()) &&
                model.evidenceHash != evidenceHash(pairs.take(total))) return@filter false
            val allowed = hashSetOf<String>()
            for (receipt in pairs.take(model.samples)) {
                for (word in listOf(receipt.word, receipt.rival)) {
                    allowed += word
                    allowed += word + receipt.context
                    if (model.features == 2 && receipt.code.isNotEmpty()) allowed += "k" + word + receipt.code
                }
            }
            if (model.weights.any { (key, value) -> key !in allowed || value !in -1.0..1.0 }) return@filter false
            if (model.format == 2 && (total < 500 || model.network?.valid(allowed.filterTo(hashSetOf()) { it.length == 24 }) != true)) return@filter false
            val checked = pairs.subList(model.samples, total).map { r ->
                ln1p(exp(model.score(r.rival, r.context, r.code) - model.score(r.word, r.context, r.code)))
            }.average()
            checked < ln1p(1.0) && abs(checked - model.after) < 1e-6
        }.sortedWith(compareByDescending<PersonalModel> { it.version == activeVersion }.thenByDescending { it.version })
    }
}

/** Verify the original ordered training prefix. New unrelated receipts must not
 * discard an otherwise usable local model. Never cross reset generations. */
internal fun PersonalBackup.retainedVersions(merged: Ledger): List<PersonalModel> {
    if (versions.isEmpty() || merged.preferences.cleared != ledger.preferences.cleared ||
        merged.preferences.associationEpoch != ledger.preferences.associationEpoch) return emptyList()
    val before = ledger.rankingHistory()
    val after = merged.rankingHistory()
    if (after.receipts == before.receipts && after.preferences.removed == before.preferences.removed) return versions
    val pairs = personalPairs(after.receipts)
    return versions.filter { it.hasEvidence(pairs) }
}

// Model-only exports include digests of the original ranking examples for validation.
// Importing a model does not append those examples to the target's learning history.
internal fun PersonalBackup.modelSnapshot(): PersonalBackup {
    val history = ledger.rankingHistory()
    return copy(terms = emptyMap(), details = emptyMap(), uses = emptyList(),
        ledger = history.copy(receipts = personalPairs(history.receipts).sortedBy { it.key }))
}

private fun PersonalBackup.restoreVersions(target: Ledger): List<PersonalModel> {
    val local = target.rankingHistory()
    val original = ledger.rankingHistory()
    val prefs = local.preferences
    if (original.preferences.cleared != prefs.cleared ||
        original.preferences.associationEpoch != prefs.associationEpoch ||
        prefs.removed.any { (key, stamp) -> original.preferences.removed[key] != stamp } ||
        local.receipts.isNotEmpty() && personalPairs(local.receipts) != personalPairs(original.receipts)) return emptyList()
    return compatibleVersions(ledger)
}

internal fun PersonalBackup.combine(
    learning: PersonalBackup?, dictionary: PersonalBackup?, models: PersonalBackup?
): PersonalBackup {
    var merged = learning?.let { ledger.merge(it.ledger) } ?: ledger
    if (dictionary != null) merged = merged.merge(dictionary.ledger)
    val prefs = merged.preferences
    val words = (dictionary ?: this).mergedTerms(ledger, terms, merged, details)
    val accepted = models?.restoreVersions(merged).orEmpty().ifEmpty { retainedVersions(merged) }
    val modern = format == 3 || dictionary?.format == 3 || learning?.format == 3
    return PersonalBackup(if (modern) 3 else 2, merged, words, accepted, if (modern) null else "zh-Hans",
        activeVersion = accepted.firstOrNull()?.version, details = mergeDetails(dictionary ?: this, prefs, words.keys),
        uses = mergeUses(dictionary ?: this, prefs, words.keys, merged.receipts))
}
