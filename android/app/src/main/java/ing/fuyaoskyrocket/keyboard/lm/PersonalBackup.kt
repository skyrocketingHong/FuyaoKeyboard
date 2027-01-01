// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln1p

@Serializable internal data class PersonalBackup(
    val format: Int,
    val ledger: Ledger,
    val terms: Map<String, String>,
    val versions: List<PersonalModel>,
    val language: String? = null,
    // Only the encrypted exchange format carries networks. Database metadata stays separate.
    val networks: Map<Long, PersonalNetwork> = emptyMap(),
    val activeVersion: Long? = null,
    val uses: List<WordUse> = emptyList()
) {
    // An independently restorable association needs its original receipt and its encrypted word.
    // Preserve the original stamp so importing this alongside Learning does not count a choice twice.
    fun associations(): PersonalBackup {
        val links = ledger.receipts.filter { it.memory?.epoch == ledger.preferences.associationEpoch }
        val needed = links.mapNotNullTo(hashSetOf()) { it.memory?.parent }
        links.mapTo(needed) { it.key }
        val rows = ledger.receipts.filter { it.key in needed || it.undoOf in needed }
        val ids = rows.mapTo(hashSetOf()) { it.word }
        return PersonalBackup(2, ledger.copy(receipts = rows), terms.filterKeys { it in ids }, emptyList(), "zh-Hans")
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
            require((data.format == 1 && data.language == null || data.format == 2 && data.language == "zh-Hans") && data.versions.size <= 5)
            data.terms.forEach { (id, word) -> require(dictionaryTerm(word) && learningId(word) == id) }
            val seen = hashSetOf<Triple<String,String,String>>()
            for (entry in data.uses) {
                entry.validate()
                require(entry.word in data.terms && seen.add(entry.identity))
            }
            data.ledger.preferences.validate()
            require(data.ledger.receipts.size <= Ledger.LIMIT)
            data.ledger.receipts.forEach(Receipt::validate)
            require(data.ledger.receipts.distinctBy { it.key }.size == data.ledger.receipts.size)
            require(data.versions.distinctBy { it.version }.size == data.versions.size)
            require(data.activeVersion == null || data.versions.any { it.version == data.activeVersion })
            require(data.networks.keys == data.versions.filter { it.format == 2 }.map { it.version }.toSet())
            require(data.format != 1 || data.networks.isEmpty())
            return data.copy(versions = data.versions.map { it.copy(network = data.networks[it.version]) })
        }
    }

    /** Filter each source before combining. A re-learned digest does not grant
     * permission to recover plaintext from a forgotten generation. */
    fun mergedTerms(local: Ledger, words: Map<String, String>, merged: Ledger): Map<String, String> {
        val prefs = merged.preferences
        val result = sortedMapOf<String, String>()
        for ((origin, entries) in listOf(local.preferences to words, ledger.preferences to terms)) {
            if (origin.cleared != prefs.cleared) continue
            for ((id, text) in entries) {
                // Vocabulary can legitimately arrive on its own, without a retained training row.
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
        if (merged != ledger || versions.isEmpty()) return emptyList()
        val pairs = personalPairs(merged.receipts)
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
    if (merged.receipts == ledger.receipts && merged.preferences.removed == ledger.preferences.removed) return versions
    val pairs = personalPairs(merged.receipts)
    return versions.filter { it.hasEvidence(pairs) }
}

// Model-only exports include digests of the original ranking examples for validation.
// Importing a model does not append those examples to the target's learning history.
internal fun PersonalBackup.modelSnapshot(): PersonalBackup =
    copy(terms = emptyMap(), uses = emptyList(), ledger = ledger.copy(receipts = personalPairs(ledger.receipts).sortedBy { it.key }))

internal fun PersonalBackup.combine(
    learning: PersonalBackup?, dictionary: PersonalBackup?, models: PersonalBackup?
): PersonalBackup {
    var merged = learning?.let { ledger.merge(it.ledger) } ?: ledger
    if (dictionary != null) merged = merged.merge(dictionary.ledger)
    val prefs = merged.preferences
    val words = (dictionary ?: this).mergedTerms(ledger, terms, merged)
    val candidates = if (models != null && models.ledger.preferences.cleared == prefs.cleared &&
        models.ledger.preferences.associationEpoch == prefs.associationEpoch &&
        prefs.removed.all { (key, stamp) -> models.ledger.preferences.removed[key] == stamp } &&
        (merged.receipts.isEmpty() || personalPairs(merged.receipts) == personalPairs(models.ledger.receipts))) {
        models.compatibleVersions(models.ledger)
    } else emptyList()
    val accepted = candidates.ifEmpty { retainedVersions(merged) }
    return PersonalBackup(2, merged, words, accepted, "zh-Hans", activeVersion = accepted.firstOrNull()?.version,
        uses = mergeUses(dictionary ?: this, prefs, words.keys))
}
