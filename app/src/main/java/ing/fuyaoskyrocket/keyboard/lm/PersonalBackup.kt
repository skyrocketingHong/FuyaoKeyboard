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
    val language: String? = null
) {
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
            return data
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
            if (model.format != 1 || !model.passed || model.version !in 1..(System.currentTimeMillis() + 86400000L) ||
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
            val checked = pairs.subList(model.samples, total).map { r ->
                ln1p(exp(model.score(r.rival, r.context) - model.score(r.word, r.context)))
            }.average()
            checked < ln1p(1.0) && abs(checked - model.after) < 1e-6
        }.sortedByDescending { it.version }
    }
}
