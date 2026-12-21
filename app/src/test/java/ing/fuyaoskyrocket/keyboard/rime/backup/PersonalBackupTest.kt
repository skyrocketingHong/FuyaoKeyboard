// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime.backup

import ing.fuyaoskyrocket.keyboard.lm.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PersonalBackupTest {
    private val source = newSource()
    private val word = learningId("九点")
    private val rival = learningId("酒店")
    private val terms = mapOf(word to "九点")
    private fun row(number: Long) = Receipt(Stamp(number, source), number, word, rival = rival, position = 1)

    @Test fun rechecksWeightsAgainstIndependentLabelsAndRejectsForeignOrMixedModels() {
        val ledger = Ledger(receipts = (1L..48).map(::row))
        val first = requireNotNull(fitPersonal(ledger.receipts.take(24), null) {})
        val second = requireNotNull(fitPersonal(ledger.receipts, first) {}).copy(version = first.version + 1)
        val backup = PersonalBackup(1, ledger, terms, listOf(first, second))
        val received = PersonalBackup.decode(Json.encodeToString(backup).encodeToByteArray())
        assertEquals(listOf(second, first), received.compatibleVersions(Ledger().merge(ledger)))
        assertTrue(received.compatibleVersions(ledger.merge(Ledger(receipts = listOf(row(49))))).isEmpty())
        for (invalid in listOf(first.copy(format = 9), first.copy(weights = mapOf(word to -1.0)),
            first.copy(weights = first.weights + ("unknown" to 0.1)), first.copy(after = 0.0))) {
            assertTrue(backup.copy(versions = listOf(invalid)).compatibleVersions(ledger).isEmpty())
        }
        assertThrows(IllegalArgumentException::class.java) {
            PersonalBackup.decode(Json.encodeToString(backup.copy(terms = mapOf(word to "酒店"))).encodeToByteArray())
        }
    }

    @Test fun aNewReceiptAfterForgettingCannotResurrectOldPlaintext() {
        val old = Ledger(receipts = listOf(row(1)))
        val remote = PersonalBackup(1, old, terms, emptyList())
        for (barrier in listOf(Preferences(cleared = Stamp(2, source)),
            Preferences().change(word, Choice.Delete, Stamp(2, source)))) {
            val local = Ledger(barrier.change(word, Choice.Normal, Stamp(3, source)), listOf(row(4)))
            val merged = local.merge(old)
            assertEquals(local, merged)
            assertTrue(remote.mergedTerms(local, emptyMap(), merged).isEmpty())
            assertTrue(remote.copy(ledger = local, terms = emptyMap()).mergedTerms(old, terms, merged).isEmpty())
        }
    }
}
