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
    val networks: Map<Long, PersonalNetwork> = emptyMap()
) {
    fun encode(): ByteArray {
        val adapters = versions.mapNotNull { model ->
            if (model.format == 2) model.version to requireNotNull(model.network) else null
        }.toMap()
        return Json.encodeToString(copy(networks = adapters)).encodeToByteArray()
    }

    companion object {
        fun decode(bytes: ByteArray): PersonalBackup {
            require(bytes.size in 1..(32 shl 20))
            val data = Json.decodeFromString<PersonalBackup>(bytes.decodeToString(throwOnInvalidSequence = true))
            require((data.format == 1 && data.language == null || data.format == 2 && data.language == "zh-Hans") && data.terms.size <= 10000 && data.versions.size <= 5)
            data.terms.forEach { (id, word) -> require(dictionaryTerm(word) && learningId(word) == id) }
            data.ledger.preferences.validate()
            require(data.ledger.receipts.size <= Ledger.LIMIT)
            data.ledger.receipts.forEach(Receipt::validate)
            require(data.ledger.receipts.distinctBy { it.key }.size == data.ledger.receipts.size)
            require(data.versions.distinctBy { it.version }.size == data.versions.size)
            require(data.networks.keys == data.versions.filter { it.format == 2 }.map { it.version }.toSet())
            require(data.format != 1 || data.networks.isEmpty())
            return data.copy(versions = data.versions.map { it.copy(network = data.networks[it.version]) })
        }
    }

    /** Filter each source before combining. A re-learned digest does not grant
     * permission to recover plaintext from a forgotten generation. */
    fun mergedTerms(local: Ledger, words: Map<String, String>, merged: Ledger): Map<String, String> {
        val prefs = merged.preferences
        val allowed = merged.receipts.mapTo(hashSetOf()) { it.word }
        allowed += prefs.decisions.filterValues { it.choice == Choice.Pin || it.choice == Choice.Ignore }.keys
        val result = sortedMapOf<String, String>()
        for ((origin, entries) in listOf(local.preferences to words, ledger.preferences to terms)) {
            if (origin.cleared != prefs.cleared) continue
            for ((id, text) in entries) {
                if (id in allowed && origin.removed[id] == prefs.removed[id]) result[id] = text
            }
        }
        return result.entries.take(10000).associate { it.key to it.value }
    }

    /** A remote model may only be restored against its original examples. Mixed
     * sources or incompatible formats require a local fit. Never combine weights. */
    fun compatibleVersions(merged: Ledger): List<PersonalModel> {
        if (merged != ledger || versions.isEmpty()) return emptyList()
        val pairs = personalPairs(merged.receipts)
        return versions.filter { model ->
            if (model.format !in 1..2 || !model.passed || model.version !in 1..(System.currentTimeMillis() + 86400000L) ||
                model.weights.size > 18000 || model.millis < 0 || model.samples !in 16..pairs.size ||
                model.validation !in 4..(pairs.size - model.samples)) return@filter false
            val total = model.samples + model.validation
            if (total / 5 != model.validation) return@filter false
            val allowed = hashSetOf<String>()
            for (receipt in pairs.take(model.samples)) {
                for (word in listOf(receipt.word, receipt.rival)) {
                    allowed += word
                    allowed += word + receipt.context
                }
            }
            if (model.weights.any { (key, value) -> key !in allowed || value !in -1.0..1.0 }) return@filter false
            if (model.format == 2 && (total < 500 || model.network?.valid(allowed.filterTo(hashSetOf()) { it.length == 24 }) != true)) return@filter false
            val checked = pairs.subList(model.samples, total).map { r ->
                ln1p(exp(model.score(r.rival, r.context, r.code) - model.score(r.word, r.context, r.code)))
            }.average()
            checked < ln1p(1.0) && abs(checked - model.after) < 1e-6
        }.sortedByDescending { it.version }
    }
}

// Model-only exports include digests of the original ranking examples for validation.
// Importing a model does not append those examples to the target's learning history.
internal fun PersonalBackup.modelSnapshot(): PersonalBackup =
    copy(terms = emptyMap(), ledger = ledger.copy(receipts = personalPairs(ledger.receipts).sortedBy { it.key }))

internal fun PersonalBackup.combine(
    learning: PersonalBackup?, dictionary: PersonalBackup?, models: PersonalBackup?
): PersonalBackup {
    var merged = learning?.let { ledger.merge(it.ledger) } ?: ledger
    if (dictionary != null) merged = merged.merge(dictionary.ledger)
    val prefs = merged.preferences
    val words = sortedMapOf<String, String>()
    for (source in listOfNotNull(this, dictionary)) {
        val origin = source.ledger.preferences
        if (origin.cleared != prefs.cleared) continue
        for ((id, word) in source.terms) {
            if (prefs.removed[id] == origin.removed[id] && prefs.decisions[id]?.choice != Choice.Delete)
                words[id] = word
        }
    }
    require(words.size <= 10000)
    val unchanged = merged.receipts == ledger.receipts && prefs.removed == ledger.preferences.removed &&
        prefs.cleared == ledger.preferences.cleared
    val candidates = if (models != null && models.ledger.preferences.cleared == prefs.cleared &&
        prefs.removed.all { (key, stamp) -> models.ledger.preferences.removed[key] == stamp } &&
        (merged.receipts.isEmpty() || personalPairs(merged.receipts) == personalPairs(models.ledger.receipts))) {
        models.compatibleVersions(models.ledger)
    } else emptyList()
    return PersonalBackup(2, merged, words, candidates.ifEmpty { if (unchanged) versions else emptyList() }, "zh-Hans")
}
