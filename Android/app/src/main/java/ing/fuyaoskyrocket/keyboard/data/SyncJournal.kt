// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.lm.Ledger
import ing.fuyaoskyrocket.keyboard.lm.mergeUses
import ing.fuyaoskyrocket.keyboard.lm.Choice
import ing.fuyaoskyrocket.keyboard.lm.PersonalBackup
import ing.fuyaoskyrocket.keyboard.lm.PersonalModel
import ing.fuyaoskyrocket.keyboard.input.voice.sha256
import kotlinx.serialization.Serializable

private val blobId = Regex("[a-f0-9]{64}")
private val deviceId = Regex("[a-f0-9]{32}")
internal const val MAX_STEPS = 7

/** A complete first record followed by a bounded set of append-only receipt batches.
 * A changed decision, word, active model or any eviction forces a new checkpoint. */
@Serializable
internal data class SyncHead(
    val source: String,
    val label: String,
    val generation: Long,
    val files: List<String>,
    val count: Int,
    val content: String,
    val dictionary: String = "",
    val dictionaryHash: String = "",
    val origin: String = source
) {
    fun validate() {
        require(deviceId.matches(source) && deviceId.matches(origin) && label.isNotBlank() && label.length <= 48 && label.none(Char::isISOControl))
        require(generation in 1..Long.MAX_VALUE / 2 && count in 0..Ledger.LIMIT)
        require(files.size in 1..MAX_STEPS && files.distinct().size == files.size && files.all(blobId::matches))
        require(blobId.matches(content))
        require(dictionary.isEmpty() && dictionaryHash.isEmpty() ||
            blobId.matches(dictionary) && blobId.matches(dictionaryHash))
    }
}

@Serializable
internal data class SyncIndex(val heads: List<SyncHead>, val version: Int = 1) {
    fun validate(previous: TransferReport) {
        require(version == 1 && heads.size <= 64 && heads.distinctBy { it.source }.size == heads.size)
        for (head in heads) {
            head.validate()
            val seen = previous.revisions[head.source] ?: continue
            if (head.generation < seen || head.generation == seen &&
                previous.receipts[head.source]?.let { it != head.files.last() } == true) throw SyncConflict()
        }
        // Do not recreate a missing or rolled back collection as an empty one.
        if (previous.revisions.keys.any { id -> heads.none { it.source == id } }) throw SyncConflict()
    }
}

internal fun PersonalBackup.forSync(models: Boolean): PersonalBackup {
    // No local metadata, model validation history or hardware calibration travels with this stream.
    val allowed = if (models) compatibleVersions(ledger).take(1) else emptyList()
    val p = ledger.preferences
    return copy(ledger = Ledger(p.copy(decisions = p.decisions.toSortedMap(), removed = p.removed.toSortedMap(),
        legacy = p.legacy.toSortedMap()), ledger.receipts.sortedBy { it.key }),
        terms = terms.toSortedMap(), versions = allowed, networks = emptyMap(),
        activeVersion = allowed.firstOrNull()?.version)
}

internal fun PersonalBackup.fingerprint(): String {
    val data = encode()
    return try { data.sha256() } finally { data.fill(0) }
}

internal fun PersonalBackup.appendSince(head: SyncHead?): PersonalBackup? {
    if (head == null || head.files.size >= MAX_STEPS || head.count !in 1 until ledger.receipts.size) return null
    val subset = copy(ledger = ledger.copy(receipts = ledger.receipts.take(head.count)))
    if (subset.fingerprint() != head.content) return null
    return PersonalBackup(2, Ledger(receipts = ledger.receipts.drop(head.count)), emptyMap(), emptyList(), "zh-Hans")
}

internal fun PersonalBackup.appendBatch(batch: PersonalBackup): PersonalBackup {
    require(batch.format == 2 && batch.language == "zh-Hans" && batch.terms.isEmpty() && batch.uses.isEmpty() && batch.versions.isEmpty())
    require(batch.ledger.receipts.isNotEmpty() && batch.ledger.preferences == Ledger().preferences)
    val rows = ledger.receipts + batch.ledger.receipts
    require(rows.size <= Ledger.LIMIT && rows.zipWithNext().all { (left, right) -> left.key < right.key })
    return copy(ledger = ledger.copy(receipts = rows))
}

// An intermediary may have relayed events from another device. Ignore those contributions,
// but retain deletion/clear barriers so a filtered import cannot resurrect old words.
internal fun PersonalBackup.withoutSources(blocked: Set<String>): PersonalBackup {
    if (blocked.isEmpty()) return this
    val rows = ledger.receipts.filterNot { it.key.source in blocked }
    val prefs = ledger.preferences
    val decisions = prefs.decisions.filterValues { it.stamp.source !in blocked || it.choice in setOf(Choice.Delete, Choice.Ignore) }
    val words = rows.mapTo(hashSetOf()) { it.word }
    words.addAll(decisions.filterValues { it.choice == Choice.Pin }.keys)
    return PersonalBackup(2, Ledger(prefs.copy(decisions = decisions, legacy = emptyMap()), rows),
        terms.filterKeys { it in words }, emptyList(), "zh-Hans",
        uses = uses.filter { it.word in words && it.latest.source !in blocked })
}

internal fun combineSources(left: PersonalBackup, right: PersonalBackup): PersonalBackup {
    require(left.language == "zh-Hans" && right.language == "zh-Hans")
    val merged = left.ledger.merge(right.ledger)
    val terms = left.mergedTerms(local = right.ledger, words = right.terms, merged = merged)
    val compatible = listOf(left, right).flatMap { it.compatibleVersions(merged) }
        .maxByOrNull(PersonalModel::version)
    return PersonalBackup(2, merged, terms, listOfNotNull(compatible), "zh-Hans",
        activeVersion = compatible?.version, uses = left.mergeUses(right,merged.preferences,terms.keys))
}
