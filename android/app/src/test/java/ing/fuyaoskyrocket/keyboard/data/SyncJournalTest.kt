// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.lm.*
import org.junit.Assert.*
import org.junit.Test

class SyncJournalTest {
    private val phone = newSource()
    private val tablet = newSource()
    private val word = learningId("圆满成功")
    private val other = learningId("工作完成")
    private val code = learningId("ymcg")
    private val hash = "7".repeat(64)
    private fun sample(n: Long, source: String = phone) =
        Receipt(Stamp(n, source), n, word, learningId("测试"), other, 2, code = code)
    private fun packet(n: Long, source: String = phone) = PersonalBackup(2,
        Ledger(receipts = (1L..n).map { sample(it, source) }), mapOf(word to "圆满成功"), emptyList(), "zh-Hans")
    private fun head(packet: PersonalBackup) = SyncHead(phone, "Phone", 2, listOf(hash),
        packet.ledger.receipts.size, packet.fingerprint())

    @Test fun independentRimeChannelNeverRequiresAPersonalPayload() {
        val plan = TransferConfig(label = "test", tree = "content://provider/tree/folder",
            passphrase = "sample synthetic phrase", parts = setOf(BackupPart.Dictionaries))
        plan.validate(TransferMode.Sync)
        assertTrue(plan.languages.isEmpty())
        val head = SyncHead(phone, "Phone", 1, emptyList(), 0, "", hash, hash)
        val prior = TransferReport(revisions = mapOf(phone to 1L))
        SyncIndex(listOf(head)).validate(prior)
        assertThrows(SyncConflict::class.java) {
            SyncIndex(listOf(head)).validate(prior.copy(dictionaries = mapOf(phone to "3".repeat(64))))
        }
        assertThrows(IllegalArgumentException::class.java) { head.copy(count = 2).validate() }
        assertThrows(IllegalArgumentException::class.java) { head.copy(dictionary = "").validate() }
        assertThrows(IllegalArgumentException::class.java) { plan.copy(parts = emptySet()).validate(TransferMode.Sync) }
        assertEquals(setOf("pinyin"), plan.copy(parts = setOf(BackupPart.Learning, BackupPart.Vocabulary)).languages)
    }

    @Test fun languageSelectionKeepsManualEntriesAndScopedDeletionMarkers() {
        val japan = wordId("romaji", "こんにちは")
        val term = WordDetail("romaji", listOf("konnichiha"), true, false, 1L, Stamp(1, tablet))
        val both = packet(1).copy(format = 3, language = null, terms = mapOf(word to "圆满成功", japan to "こんにちは"),
            details = mapOf(japan to term))
        val subset = both.forSync(setOf("romaji"), false)
        assertEquals(mapOf(japan to "こんにちは"), subset.terms)
        assertEquals(mapOf(japan to term), subset.details)
        assertEquals(subset, PersonalBackup.decode(subset.encode()))
        assertEquals(subset, subset.withoutSources(setOf(phone)))
        assertTrue(subset.withoutSources(setOf(tablet)).terms.isEmpty())
        checkPersonalPart(BackupPart.PersonalJapanese, subset)
        assertThrows(IllegalArgumentException::class.java) { checkPersonalPart(BackupPart.PersonalEnglish, subset) }
        assertEquals(both, combineSources(packet(1), subset))
        val removed = Preferences().change(japan, Choice.Delete, Stamp(2, tablet), "romaji")
        val reset = subset.copy(ledger = Ledger(removed), terms = emptyMap(), details = emptyMap())
        assertThrows(IllegalArgumentException::class.java) { checkPersonalPart(BackupPart.PersonalMandarin, reset) }
        val restored = combineSources(both, reset)
        assertEquals(mapOf(word to "圆满成功"), restored.terms)
        assertTrue(restored.details.isEmpty())
        assertEquals(restored, combineSources(restored, both))
        assertEquals(setOf("pinyin"), both.forSync(setOf("pinyin"), false).ledger.receipts.map { it.language }.toSet())
    }

    @Test fun importedWordKeepsItsAliasesAndFrequencyAcrossSyncAndCannotBypassADelete() {
        val detail = WordDetail("pinyin", emptyList(), true, false, 1L, Stamp(1,phone),
            fixedCodes = setOf(code), frequency = 42)
        val source = PersonalBackup(3,Ledger(),mapOf(word to "圆满成功"),emptyList(),details=mapOf(word to detail))
        val snapshot = source.forSync(setOf("pinyin"), false)
        assertEquals(source, snapshot)
        checkPersonalPart(BackupPart.PersonalMandarin,snapshot)
        assertEquals(source, PersonalBackup.decode(snapshot.encode()))
        assertEquals(source, combineSources(snapshot,snapshot))
        val english = source.forSync(setOf("english"),false)
        assertTrue(english.details.isEmpty())
        assertTrue(english.terms.isEmpty())
        assertTrue(snapshot.withoutSources(setOf(phone)).details.isEmpty())
        assertTrue(snapshot.withoutSources(setOf(phone)).terms.isEmpty())
        val delete = Preferences().change(word,Choice.Delete,Stamp(2,tablet))
        val purge = PersonalBackup(3,Ledger(delete),emptyMap(),emptyList())
        assertEquals(purge,combineSources(snapshot,purge))
        assertEquals(purge,combineSources(purge,snapshot))
        val reset = Preferences().resetLanguages(setOf("pinyin"),Stamp(3,tablet))
        val empty = PersonalBackup(3,Ledger(reset),emptyMap(),emptyList())
        assertEquals(empty,combineSources(snapshot,empty))
        assertEquals(empty,combineSources(empty,snapshot))
    }

    @Test fun appendOnlyUsesExactPrefixAndCompactsAtLimit() {
        val old = packet(2)
        val fresh = packet(4)
        val first = head(old)
        val delta = requireNotNull(fresh.appendSince(first))
        assertEquals(2, delta.ledger.receipts.size)
        assertTrue(delta.terms.isEmpty())
        assertEquals(fresh, old.appendBatch(PersonalBackup.decode(delta.encode())))
        assertNull(fresh.appendSince(first.copy(files = List(MAX_STEPS) { it.toString().repeat(64) })))
        assertNull(fresh.appendSince(first.copy(content = "0".repeat(64))))
        assertThrows(IllegalArgumentException::class.java) { fresh.appendBatch(delta) }
        assertThrows(IllegalArgumentException::class.java) { old.appendBatch(delta.copy(terms = old.terms)) }
    }

    @Test fun deletionAndReorderingNeverPatchAnUnrelatedStream() {
        val old = packet(2)
        val removed = old.ledger.preferences.change(word, Choice.Delete, Stamp(3, tablet))
        val purge = PersonalBackup(2, Ledger(removed), emptyMap(), emptyList(), "zh-Hans")
        val result = combineSources(old, purge)
        assertTrue(result.terms.isEmpty())
        assertEquals(result, combineSources(result, old))
        assertEquals(result, combineSources(old, result))
        assertNull(packet(4).copy(ledger = Ledger(removed, packet(4).ledger.receipts)).appendSince(head(old)))
        assertThrows(IllegalArgumentException::class.java) {
            combineSources(old, old.copy(ledger = Ledger(receipts = listOf(sample(1).copy(position = 3)))))
        }
    }

    @Test fun offlineDevicesMergeOnceAndRejectRolledBackIndex() {
        val phoneData = packet(4)
        val tabletData = packet(4, tablet)
        val merged = combineSources(phoneData, tabletData)
        assertEquals(8, merged.ledger.receipts.size)
        assertEquals(merged, combineSources(tabletData, phoneData))
        assertEquals(merged, combineSources(merged, phoneData))
        val latest = head(merged)
        val report = TransferReport(revisions = mapOf(phone to 2L), receipts = mapOf(phone to hash))
        SyncIndex(listOf(latest)).validate(report)
        for (heads in listOf(emptyList(), listOf(latest.copy(generation = 1)),
            listOf(latest.copy(files = listOf("8".repeat(64)))))) {
            assertThrows(SyncConflict::class.java) { SyncIndex(heads).validate(report) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            SyncIndex(listOf(latest,latest)).validate(report)
        }
        assertThrows(IllegalArgumentException::class.java) {
            latest.copy(files = listOf("../payload")).validate()
        }
    }

    @Test fun differentDevicesKeepBothVocabulariesInEitherOrder() {
        val left = packet(1)
        val entry = sample(1, tablet).copy(word = other, rival = word)
        val right = packet(0).copy(ledger = Ledger(receipts = listOf(entry)), terms = mapOf(other to "工作完成"))
        val merged = combineSources(left, right)
        assertEquals(left.terms + right.terms, merged.terms)
        assertEquals(merged, combineSources(right, left))
        assertEquals(merged, combineSources(merged, left))
        val limited = merged.withoutSources(setOf(tablet))
        assertEquals(left.terms, limited.terms)
        assertEquals(left.ledger.receipts, limited.ledger.receipts)
        val deleted = Preferences().change(word, Choice.Delete, Stamp(2, tablet))
        val stale = combineSources(merged, packet(0).copy(ledger = Ledger(deleted), terms = emptyMap()))
        assertFalse(word in stale.terms)
        val again = deleted.change(word, Choice.Normal, Stamp(3, tablet))
        val fresh = packet(0).copy(ledger = Ledger(again, listOf(sample(4, tablet))))
        val combined = combineSources(merged, fresh)
        assertEquals(fresh.terms + right.terms, combined.terms)
        assertEquals(listOf(sample(4, tablet)), combined.ledger.receipts)
    }

    @Test fun mergingDoesNotSilentlyTruncateSavedWordsOrForgetStandaloneVocabulary() {
        val terms = (0 until 10000).associate {
            val text = "字" + (0x4e00 + it).toChar()
            learningId(text) to text
        }
        val dictionary = packet(0).copy(terms = terms)
        assertEquals(terms, combineSources(dictionary, dictionary).terms)
        val joined = combineSources(dictionary, packet(1, tablet))
        assertEquals(10001,joined.terms.size)
        assertEquals(joined,combineSources(packet(1,tablet),dictionary))
        assertEquals(joined,combineSources(joined,dictionary))
        assertEquals(joined,PersonalBackup.decode(joined.encode()))
    }

    @Test fun modelsRequireOriginalTrainingPairsAndRespectSharingScope() {
        val local = packet(30).let { data ->
            data.copy(ledger = Ledger(receipts = data.ledger.receipts.mapIndexed { index, row ->
                if (index % 2 == 0) row else row.copy(word = learningId("校车"), rival = learningId("小车"))
            }))
        }
        val model = requireNotNull(fitPersonal(local.ledger.receipts, null) {})
        assertTrue(model.passed)
        assertTrue(model.score(word,"",code) > model.score(word,""))
        val data = local.copy(versions = listOf(model), activeVersion = model.version)
        assertEquals(listOf(model), data.forSync(true).versions)
        assertTrue(data.forSync(false).versions.isEmpty())
        assertTrue(combineSources(data, packet(1, tablet)).versions.isEmpty())
        assertTrue(data.copy(versions = listOf(model.copy(evidenceHash = hash))).forSync(true).versions.isEmpty())
        assertTrue(data.copy(versions = listOf(model.copy(features = 3))).forSync(true).versions.isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            PersonalBackup.decode(data.copy(activeVersion = model.version - 1).encode())
        }
    }

    @Test fun optInSectionsDoNotLeakDeviceFilesOrOtherPreferences() {
        assertFalse(BackupPart.KeyCalibration in BackupPart.defaults)
        val sync = TransferConfig(label = "Tablet", tree = "content://provider/tree/folder",
            passphrase = "sample synthetic phrase")
        sync.validate(TransferMode.Sync)
        assertFalse(sync.toString().contains("synthetic"))
        for (part in listOf(BackupPart.Settings, BackupPart.Clipboard, BackupPart.KeyCalibration, BackupPart.TextModel)) {
            assertThrows(IllegalArgumentException::class.java) { sync.copy(parts = sync.parts + part).validate(TransferMode.Sync) }
        }
        val row = sample(1).copy(memory = PhraseEvidence(epoch = Stamp(), cuts = listOf(2)))
        val data = packet(0).copy(ledger = Ledger(receipts = listOf(row, sample(2))))
        val links = data.associations()
        assertEquals(listOf(row), links.ledger.receipts)
        assertEquals(links, links.associations())
        assertEquals(data.ledger, data.ledger.merge(links.ledger))
        assertTrue(data.copy(ledger = data.ledger.copy(preferences =
            Preferences(associationEpoch = Stamp(3, phone)))).associations().terms.isEmpty())
    }

    @Test fun durableCountersMergeByOriginAndRespectUndoAndDeletion() {
        val first = WordUse(word,code,Stamp(10,phone),7,10)
        val old = packet(0).copy(uses=listOf(first))
        val revoked = old.copy(uses=listOf(first.copy(latest=Stamp(11,phone),count=6)))
        val other = packet(0).copy(uses=listOf(first.copy(latest=Stamp(3,tablet),count=1)))
        val both = combineSources(combineSources(old,other),revoked)
        assertEquals(7L,both.uses.sumOf { it.count })
        assertEquals(both,combineSources(both,old))
        assertEquals(both,PersonalBackup.decode(both.encode()))
        val barrier = Preferences().change(word,Choice.Delete,Stamp(15,phone))
        val removed = packet(0).copy(ledger=Ledger(barrier),terms=emptyMap())
        assertTrue(combineSources(both,removed).uses.isEmpty())
        assertTrue(both.modelSnapshot().uses.isEmpty())
    }
}
