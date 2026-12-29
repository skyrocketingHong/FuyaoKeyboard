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
    private fun varied(number: Long) = if (number % 2 == 0L) row(number) else row(number).copy(
        word = learningId("校车"), rival = learningId("小车")
    )

    @Test fun rechecksWeightsAgainstIndependentLabelsAndRejectsForeignOrMixedModels() {
        val ledger = Ledger(receipts = (1L..48).map(::varied))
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

    @Test fun encryptedPayloadCarriesValidatedNetworksWithoutImportingTrainingHistory() {
        val rows = (1L..500).map { varied(it).copy(context = word, code = rival, time = it) }
        val fit = requireNotNull(fitPersonal(rows, null) {})
        // A fitted network contributes to the held-out loss verified on import.
        val neural = if (fit.network != null) fit else fit.copy(
            format = 2, network = PersonalNetwork(DoubleArray(384), emptyMap())
        )
        val original = PersonalBackup(2, Ledger(receipts = rows), terms, listOf(neural), "zh-Hans")
        val models = PersonalBackup.decode(original.modelSnapshot().encode())
        val fresh = PersonalBackup(2, Ledger(), emptyMap(), emptyList(), "zh-Hans")
        val result = fresh.combine(null, null, models)
        assertNotNull(result.versions.single().network)
        assertTrue(result.ledger.receipts.isEmpty())
        assertTrue(result.terms.isEmpty())
        val bad = neural.copy(network = PersonalNetwork(DoubleArray(1), emptyMap()))
        assertTrue(models.copy(versions = listOf(bad)).compatibleVersions(models.ledger).isEmpty())
        val dictionary = original.copy(ledger = Ledger(), versions = emptyList())
        val imported = fresh.combine(null, dictionary, null)
        assertEquals(terms, imported.terms)
        assertEquals(imported, imported.combine(null, dictionary, null))
        val forgotten = fresh.copy(ledger = Ledger(Preferences().change(word, Choice.Delete, Stamp(1, source))))
        assertTrue(forgotten.combine(null, dictionary, models).terms.isEmpty())
        assertTrue(forgotten.combine(null, dictionary, models).versions.isEmpty())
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

    @Test fun authenticatedStreamingRoundTripAndInterruptedTransfer() {
        val file = kotlin.io.path.createTempFile().toFile()
        try {
            val words = (1..35000).associate {
                val term = "字" + (0x3400+it%20000).toChar() + (0x4e00+it/20000).toChar()
                learningId(term) to term
            }
            val data = PersonalBackup(2, Ledger(), words, emptyList(), "zh-Hans")
            BackupProtection(true,false,false,"synthetic passphrase".toCharArray()).use { p ->
                data.protectTo(file,p,"Vocabulary")
                val restored = readPacket(file,p,"Vocabulary")
                assertEquals(data,restored)
                assertEquals(data.contentHash(),restored.contentHash())
                java.io.RandomAccessFile(file,"rw").use { it.setLength(it.length()-1) }
                assertThrows(Exception::class.java) { readPacket(file,p,"Vocabulary") }
            }
        } finally { file.delete() }
    }

    @Test fun unrelatedAdditionsPreserveModelsButOldAssociationGenerationsCannotReturn() {
        val rows = (1L..25).map(::varied)
        val ledger = Ledger(receipts=rows)
        val active = requireNotNull(fitPersonal(rows,null) {})
        val local = PersonalBackup(2,ledger,terms,listOf(active),"zh-Hans")
        val appended = ledger.copy(receipts=rows + row(26).copy(rival="",position=1))
        assertEquals(listOf(active),local.retainedVersions(appended))
        val clean = ledger.withoutAssociations(Stamp(27,source))
        assertTrue(local.retainedVersions(clean).isEmpty())
        val after = local.copy(ledger=clean,versions=emptyList())
        assertTrue(after.combine(local,local,local).versions.isEmpty())
        assertTrue(local.retainedVersions(ledger.copy(receipts=rows.drop(1))).isEmpty())
    }
}
