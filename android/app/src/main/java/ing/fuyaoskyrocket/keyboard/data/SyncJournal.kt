// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.lm.Ledger
import ing.fuyaoskyrocket.keyboard.lm.mergeUses
import ing.fuyaoskyrocket.keyboard.lm.wordLanguages
import ing.fuyaoskyrocket.keyboard.lm.Choice
import ing.fuyaoskyrocket.keyboard.lm.PersonalBackup
import ing.fuyaoskyrocket.keyboard.lm.PersonalModel
import ing.fuyaoskyrocket.keyboard.lm.contentHash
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
        if (files.isEmpty()) {
            // Rime-only devices publish no learning attachment, even an empty one.
            require(count == 0 && content.isEmpty() && dictionary.isNotEmpty())
        } else {
            require(files.size <= MAX_STEPS && files.distinct().size == files.size && files.all(blobId::matches))
            require(blobId.matches(content))
        }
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
            if (head.generation < seen || head.generation == seen && (
                    previous.receipts[head.source]?.let { it != head.files.lastOrNull() } == true ||
                    previous.dictionaries[head.source]?.let { it != head.dictionary } == true)) throw SyncConflict()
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
        legacy = p.legacy.toSortedMap(), languages = p.languages.toSortedMap(), resets = p.resets.toSortedMap()),
        ledger.receipts.sortedBy { it.key }),
        terms = terms.toSortedMap(), details = details.toSortedMap(), versions = allowed, networks = emptyMap(),
        activeVersion = allowed.firstOrNull()?.version)
}

/** Apply the same language selection in both directions. A subset cannot retain an unrelated model. */
internal fun PersonalBackup.forSync(languages: Set<String>, models: Boolean): PersonalBackup {
    if (languages == wordLanguages ||
        format == 2 && "pinyin" in languages) return forSync(models)
    val subset = selectLanguages(languages)
    return subset.copy(versions = versions, activeVersion = activeVersion).forSync(models)
}

internal fun PersonalBackup.fingerprint() = contentHash()

internal fun PersonalBackup.appendSince(head: SyncHead?): PersonalBackup? {
    if (head == null || head.files.size >= MAX_STEPS || head.count !in 1 until ledger.receipts.size) return null
    val subset = copy(ledger = ledger.copy(receipts = ledger.receipts.take(head.count)))
    if (subset.fingerprint() != head.content) return null
    return PersonalBackup(format, Ledger(receipts = ledger.receipts.drop(head.count)), emptyMap(), emptyList(), language)
}

internal fun PersonalBackup.appendBatch(batch: PersonalBackup): PersonalBackup {
    require(batch.format == format && batch.language == language && batch.details.isEmpty() &&
        batch.terms.isEmpty() && batch.uses.isEmpty() && batch.versions.isEmpty())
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
    val allowed = details.filterValues { it.stamp.source !in blocked }
    if (rows.size == ledger.receipts.size && prefs.legacy.isEmpty() && decisions.size == prefs.decisions.size &&
        allowed.size == details.size && uses.none { it.latest.source in blocked }) return this
    words.addAll(allowed.keys)
    words.removeAll(details.keys - allowed.keys)
    val scoped = prefs.copy(decisions = decisions, legacy = emptyMap(),
        languages = prefs.languages.filterKeys { it in decisions || it in prefs.removed })
    return PersonalBackup(format, Ledger(scoped, rows),
        terms.filterKeys { it in words }, emptyList(), language, details = allowed,
        uses = uses.filter { it.word in words && it.latest.source !in blocked })
}

internal fun combineSources(left: PersonalBackup, right: PersonalBackup): PersonalBackup {
    require(left.format in 2..3 && right.format in 2..3)
    val merged = left.ledger.merge(right.ledger)
    val terms = left.mergedTerms(local = right.ledger, words = right.terms, merged = merged, localDetails = right.details)
    val compatible = listOf(left, right).flatMap { it.compatibleVersions(merged) }
        .maxByOrNull(PersonalModel::version)
    val format = maxOf(left.format, right.format)
    return PersonalBackup(format, merged, terms, listOfNotNull(compatible), if (format == 2) "zh-Hans" else null,
        activeVersion = compatible?.version, uses = left.mergeUses(right, merged.preferences, terms.keys),
        details = left.mergeDetails(right, merged.preferences, terms.keys))
}
