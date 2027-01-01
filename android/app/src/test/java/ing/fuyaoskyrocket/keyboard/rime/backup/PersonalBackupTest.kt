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

    @Test fun standaloneMandarinModelsIgnoreOtherLanguagesButStillRespectMandarinBarriers() {
        val pairs = (1L..24).map(::varied)
        val model = requireNotNull(fitPersonal(pairs, null) {})
        val old = PersonalBackup(2, Ledger(receipts = pairs), terms, listOf(model), "zh-Hans")
        val packet = PersonalBackup.decode(old.modelSnapshot().encode())
        val english = wordId("english", "test")
        val unrelated = Preferences().change(wordId("english", "old"), Choice.Delete, Stamp(25, source), "english")
        val foreign = Ledger(unrelated, listOf(Receipt(Stamp(26, source), 26, english, language = "english")))
        val target = PersonalBackup(3, foreign, emptyMap(), emptyList())
        val restored = target.combine(null, null, packet)
        assertEquals(listOf(model), restored.versions)
        assertEquals(foreign, restored.ledger)
        assertTrue(restored.terms.isEmpty())
        val reset = foreign.preferences.resetLanguages(setOf("english"), Stamp(27, source))
        assertEquals(listOf(model), restored.retainedVersions(Ledger(reset)))
        val mixed = old.ledger.merge(foreign)
        assertEquals(listOf(model), old.compatibleVersions(mixed))
        val snapshot = target.copy(ledger = mixed, versions = listOf(model)).modelSnapshot()
        assertEquals(old.ledger, snapshot.ledger)
        assertEquals(listOf(model), snapshot.compatibleVersions(snapshot.ledger))
        for (barrier in listOf(
            unrelated.resetLanguages(setOf("pinyin"), Stamp(28, source)),
            unrelated.change(word, Choice.Ignore, Stamp(29, source)),
            unrelated.change(rival, Choice.Delete, Stamp(30, source)),
            unrelated.copy(associationEpoch = Stamp(31, source))
        )) {
            val protected = target.copy(ledger = foreign.copy(preferences = barrier))
            assertTrue(protected.combine(null, null, packet).versions.isEmpty())
            assertTrue(restored.retainedVersions(protected.ledger).isEmpty())
        }
    }

    @Test fun mergeAutomaticReadingsWithoutResurrectingExplicitlyEditedOnes() {
        val id = learningId("重庆")
        fun packet(detail: WordDetail) = PersonalBackup(3, Ledger(), mapOf(id to "重庆"), emptyList(),
            details = mapOf(id to detail))
        val a = WordDetail("pinyin", listOf("zhong qing"), false, false, 1, Stamp(1, source), setOf(word))
        val b = WordDetail("pinyin", listOf("chong qing"), false, false, 2, Stamp(2, newSource()), setOf(rival))
        val first = packet(a)
        val second = packet(b)
        val both = first.combine(second, second, null)
        assertEquals(both, second.combine(first, first, null))
        assertEquals(both, both.combine(second, second, null))
        assertEquals(both, first.combine(both, both, null))
        val info = both.details.getValue(id)
        assertEquals(listOf("chong qing", "zhong qing"), info.readings)
        assertEquals(setOf(word, rival).sorted(), info.fixedCodes.toList())
        val unknownDate = packet(a.copy(added = 0))
        assertEquals(first, first.combine(unknownDate, unknownDate, null))
        assertEquals(first, unknownDate.combine(first, first, null))
        val manual = packet(a.copy(manual = true, fixedCodes = emptySet()))
        assertEquals(manual, manual.combine(both, both, null))
        assertEquals(manual, both.combine(manual, manual, null))
        val edited = packet(b.copy(manual = true, fixedCodes = emptySet()))
        assertEquals(edited, edited.combine(manual, manual, null))
        val removed = Preferences().change(id, Choice.Delete, Stamp(3, source))
        val reset = PersonalBackup(3, Ledger(removed), emptyMap(), emptyList())
        assertEquals(reset, both.combine(reset, reset, null))
    }

    @Test fun legacyGeneratedFrequencyIsCorrectedOnceAfterJoiningSplitEvidence() {
        val generated = Receipt(Stamp(2, source), 2, word, derived = true)
        val oldUsage = WordUse(word, "", generated.key, 2, 2)
        val reading = oldUsage.copy(code = learningId("jiudian"))
        val legacy = PersonalBackup(2, Ledger(), terms, emptyList(), "zh-Hans", uses = listOf(oldUsage, reading))
        val rows = listOf(row(1), generated, generated.copy(key = Stamp(3, source)),
            generated.copy(key = Stamp(1, newSource())))
        val fixed = legacy.upgradeUses(rows)
        assertEquals(3, fixed.format)
        assertEquals(listOf(oldUsage.copy(count = 1), reading), fixed.uses)
        assertSame(fixed, fixed.upgradeUses(rows))
        assertEquals(legacy.uses, legacy.upgradeUses().uses)
        val all = legacy.copy(ledger = Ledger(receipts = rows)).upgradeUses()
        assertEquals(fixed.uses, all.uses)
        assertEquals(fixed.uses, fixed.combine(null, legacy.upgradeUses(rows), null).uses)
    }

    @Test fun clearingOneLanguageOrUndoingOneWordOnlyInvalidatesItsOwnFrequency() {
        val japanese = wordId("romaji", "日本")
        val ja = Receipt(Stamp(2, source), 2, japanese, language = "romaji")
        val packet = PersonalBackup(3, Ledger(receipts = listOf(row(1), ja)), terms + (japanese to "日本"),
            emptyList(), uses = listOf(WordUse(word, "", Stamp(1, source), 1, 1)),
            details = mapOf(japanese to WordDetail("romaji", listOf("nihon"), false, false, 2, ja.key)))
        val english = Receipt(Stamp(3, source), 3, wordId("english", "dog"), language = "english")
        val next = packet.ledger.merge(Ledger(receipts = listOf(english)))
        assertTrue(requireNotNull(packet.invalidatedWords(next, packet.terms.keys, packet.uses)).isEmpty())
        val undo = ja.copy(key = Stamp(4, source), undoOf = ja.key, undo = true)
        val revised = next.merge(Ledger(receipts = listOf(undo)))
        assertEquals(setOf(japanese), packet.invalidatedWords(revised, packet.terms.keys, packet.uses))
        val clear = next.merge(Ledger(Preferences().resetLanguages(setOf("romaji"), Stamp(5, source))))
        assertEquals(setOf(japanese), packet.invalidatedWords(clear, terms.keys, packet.uses))
        assertEquals(setOf(word), packet.invalidatedWords(next, packet.terms.keys, emptyList()))
        val all = Ledger(Preferences().resetLanguages(wordLanguages, Stamp(6, source)))
        assertNull(packet.invalidatedWords(all, emptySet(), emptyList()))
    }

    @Test fun partialLegacyRestoresReconcileOnlyAnExactlyProvenGeneratedCount() {
        val generated = Receipt(Stamp(2, source), 2, word, derived = true)
        val old = WordUse(word, "", generated.key, 2, 2)
        val legacy = PersonalBackup(2, Ledger(), terms, emptyList(), "zh-Hans", uses = listOf(old))
        val rows = listOf(row(1), generated)
        val evidence = legacy.copy(ledger = Ledger(receipts = rows), terms = emptyMap(), uses = emptyList())
        val raw = legacy.upgradeUses()
        val fixed = legacy.upgradeUses(rows)
        val complete = raw.combine(evidence, fixed, null)
        assertEquals(1L, complete.uses.single().count)
        assertEquals(complete, complete.combine(null, raw, null))
        assertEquals(complete, complete.combine(evidence, fixed, null))
        assertEquals(complete, raw.combine(complete, complete, null))
        assertEquals(complete.uses, raw.mergeUses(complete, Preferences(), terms.keys))
        fun conflicts(left: PersonalBackup, right: PersonalBackup, history: PersonalBackup? = evidence) =
            assertThrows(IllegalArgumentException::class.java) { left.combine(history, right, null) }
        conflicts(raw, fixed, null)
        conflicts(raw, fixed.copy(uses = listOf(old.copy(count = 0))))
        conflicts(raw, fixed.copy(uses = listOf(old.copy(count = 1, time = 1))))
        conflicts(raw.copy(uses = listOf(old.copy(code = rival))),
            fixed.copy(uses = listOf(old.copy(code = rival, count = 1))))
        conflicts(raw, fixed, evidence.copy(ledger = Ledger(receipts = listOf(generated.copy(key = Stamp(3, source))))))
        conflicts(raw, fixed, evidence.copy(ledger = Ledger(receipts = listOf(generated.copy(key = Stamp(2, newSource()))))))
        val cleared = Ledger(Preferences(cleared = Stamp(4, source)))
        conflicts(raw.copy(ledger = cleared), fixed.copy(ledger = cleared))
    }

    @Test fun rejectCrossLanguageReferencesWhileAllowingMissingLegacyOwners() {
        val original = row(1)
        val english = wordId("english", "test")
        val foreign = Receipt(Stamp(2, source), 2, english, language = "english")
        val detail = WordDetail("english", emptyList(), true, false, 2, foreign.key)
        val packet = PersonalBackup(3, Ledger(), terms + (english to "test"), emptyList(),
            details = mapOf(english to detail))
        fun validate(data: PersonalBackup, vararg rows: Receipt) =
            PersonalBackup.validate(data.copy(ledger = data.ledger.copy(receipts = rows.toList())))
        validate(packet, original, foreign)
        assertThrows(IllegalArgumentException::class.java) { validate(packet, foreign.copy(language = "pinyin")) }
        assertThrows(IllegalArgumentException::class.java) { validate(packet, original.copy(rival = english)) }
        val noTerms = packet.copy(terms = emptyMap(), details = emptyMap())
        val barrier = noTerms.copy(ledger = Ledger(Preferences().change(english, Choice.Delete, Stamp(4, source), "english")))
        assertThrows(IllegalArgumentException::class.java) { validate(barrier, original.copy(rival = english)) }
        for (bad in listOf(
            foreign.copy(undo = true, undoOf = original.key),
            foreign.copy(word = original.word, retained = original.key),
            foreign.copy(position = 1, memory = PhraseEvidence(Stamp(), listOf(word), original.key)),
            original.copy(key = Stamp(2, source), undo = true, undoOf = original.key, word = rival)
        )) {
            assertThrows(IllegalArgumentException::class.java) { validate(noTerms, original, bad) }
            validate(noTerms, bad)
        }
    }
}
