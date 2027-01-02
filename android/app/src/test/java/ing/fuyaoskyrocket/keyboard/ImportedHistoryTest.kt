// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.core.NativeCandidates
import ing.fuyaoskyrocket.keyboard.core.NativeComposition
import ing.fuyaoskyrocket.keyboard.nativeime.NativeWord
import ing.fuyaoskyrocket.keyboard.profiles.KeyboardProfile
import ing.fuyaoskyrocket.keyboard.rime.backup.RimeSyncArchive
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.CancellationException
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImportedHistoryTest {
    @get:Rule val temp = TemporaryFolder()
    private val stamp = Stamp(1,newSource())
    private val empty = PersonalBackup(3,Ledger(),emptyMap(),emptyList())
    private fun snapshot(dir: File, id: String, rows: String) = dir.resolve("$id.userdb.txt").apply {
        writeText("#@/db_name\t$id\n#@/db_type\tuserdb\n$rows")
    }

    private fun ImportedHistory.inspect(existing: PersonalBackup = empty, progress: (ImportProgress) -> Unit = {}):
        ImportedHistory.Receipt {
        val words = existing.terms.toMutableMap()
        return apply(existing.ledger.preferences,stamp,12,true,existing.details::get,words::containsKey,
            { entry,_ -> words[entry.id] = entry.word },{ words.size },progress)
    }

    @Test fun multipleDevicesMergeOnceWithNoFakeChoicesOrSeparateVocabulary() {
        val one = snapshot(temp.newFolder(),"rime_ice",
            "ce shi \t测试\tc=8 d=1\nce shi \t侧室\tc=6\nce shi\t册式\tc=-1\nmi ma\t密码\tc=9\nbad\n")
        val two = snapshot(temp.newFolder(),"fuyao_rime","ce'shi\t侧室\tc=10\nce shi\t测试\tc=2\n")
        val history = ImportedHistory.read(listOf(one,two))
        assertEquals(ImportedHistory.Receipt(2,0,2,3,2),history.inspect())
        val merged = empty.absorb(history,stamp,12)
        val again = ImportedHistory.read(listOf(two,one))
        assertEquals(merged,merged.absorb(again,stamp,45))
        assertEquals(ImportedHistory.Receipt(0,0,4,3,2),again.inspect(merged))
        assertEquals(2,merged.terms.size)
        assertEquals(10,merged.details.getValue(learningId("侧室")).frequency)
        assertEquals(8,merged.details.getValue(learningId("测试")).frequency)
        assertTrue(merged.ledger.receipts.isEmpty())
        assertTrue(merged.uses.isEmpty())
        val restored = PersonalBackup.decode(merged.encode())
        assertEquals(merged,restored)
        val value = restored.details.getValue(learningId("测试"))
        assertFalse(value.manual)
        assertTrue(value.rime?.enabled == true)
        for ((method, raw) in mapOf("pinyin" to "ce'shi","flypy" to "ceui","t9" to "23744"))
            assertTrue(value.aliases("测试").intersect(queryAliases(method,raw)).isNotEmpty())
        assertTrue(value.aliases("测试").intersect(queryAliases("english","ceshi")).isEmpty())
    }

    @Test fun updatesAndAlternateReadingsRetainExistingSpellingAndLearningIdentity() {
        val file = snapshot(temp.newFolder(),"fuyao_rime","chong qing\t重庆\tc=10\nzhong qing\t重庆\tc=2\n")
        val id = learningId("重庆")
        val prior = empty.copy(terms=mapOf(id to "重庆"),
            details=mapOf(id to WordDetail("pinyin",listOf("chong qing"),true,false,10,stamp)),
            ledger=Ledger(Preferences().change(id,Choice.Pin,stamp)))
        val batch = ImportedHistory.read(listOf(file))
        val after = prior.absorb(batch,stamp,123)
        assertEquals(ImportedHistory.Receipt(0,1,1,0,1),batch.inspect(prior))
        assertEquals(listOf("chong qing"),after.details.getValue(id).readings)
        assertEquals(listOf("chong qing","zhong qing"),after.details.getValue(id).allReadings)
        assertEquals(10,after.details.getValue(id).frequency)
        assertEquals(prior.ledger,after.ledger)
        assertEquals(after,after.combine(prior,prior,null))
        val native = FrequencyWeights.native(emptyList(),after.details.mapValues { it.value.frequency },emptySet())
        val live = FrequencyWeights.rime(listOf(file))
        assertEquals(native,live)
        assertEquals(kotlin.math.ln1p(10.0),FrequencyModel(1,native,live).weight("native:zh-Hans","重庆"),0.0)
        val ignored = prior.copy(ledger=Ledger(Preferences().change(id,Choice.Ignore,stamp)))
        assertEquals(ignored,ignored.absorb(batch,stamp,321))
        val removed = empty.copy(ledger=Ledger(Preferences().change(id,Choice.Delete,stamp)))
        assertEquals(removed,removed.absorb(batch,stamp,321))
    }

    @Test fun rejoiningImportsKeepsBothReadingsWithoutAddingFrequenciesOrRestoringDeletedGenerations() {
        val id = learningId("重庆")
        fun packet(sound: String, n: Int, rev: Long): PersonalBackup {
            val file = snapshot(temp.newFolder(),"pinyin",sound+"\t重庆\tc="+n+"\n")
            return empty.absorb(ImportedHistory.read(listOf(file)),Stamp(rev,newSource()),rev)
        }
        val left = packet("chong qing",40,1)
        val right = packet("zhong qing",3,2)
        val both = left.combine(right,right,null)
        assertEquals(both,right.combine(left,left,null))
        assertEquals(both,both.combine(right,right,null))
        assertEquals(both,both.combine(left,left,null))
        val info = both.details.getValue(id)
        assertEquals(40,info.frequency)
        assertEquals(setOf("chong qing","zhong qing"),info.allReadings.toSet())
        val edited = info.withReadings(listOf("chong qing"),true,emptySet(),Stamp(8,newSource()))
        val changed = both.copy(details=mapOf(id to edited))
        assertEquals(changed,changed.combine(right,right,null))
        val cleared = empty.copy(ledger=Ledger(Preferences(cleared=stamp)))
        val old = ImportedHistory.read(listOf(snapshot(temp.newFolder(),"pinyin","chong qing\t重庆\tc=41\n")))
        assertEquals(cleared,cleared.absorb(old,stamp,9))
        assertEquals(1,cleared.absorb(old,stamp,9,cleared.ledger.preferences).terms.size)
    }

    @Test fun addingAReadingRetainsOlderDigestsAndExplicitReplacementDropsThem() {
        val code = learningId("native:pinyin:chongqing")
        val old = WordDetail("pinyin",emptyList(),true,false,1,stamp,setOf(code),frequency=29)
        val extra = old.withReadings(listOf("zhong qing"),false,emptySet(),Stamp(2,stamp.source))
        assertTrue(extra.aliases("重庆").contains(code))
        assertEquals(29,extra.frequency)
        val edit = extra.withReadings(listOf("zhong qin"),true,emptySet(),Stamp(3,stamp.source))
        assertFalse(edit.aliases("重庆").contains(code))
    }

    @Test fun importedAliasesSurviveRemovingPersonalCopyAndHistoryClearKeepsOnlySavedReadings() {
        val file = snapshot(temp.newFolder(),"pinyin","zhong qing\t重庆\tc=12\n")
        val id = learningId("重庆")
        val original = empty.absorb(ImportedHistory.read(listOf(file)),stamp,10)
        val imported = original.details.getValue(id)
        val manual = imported.withReadings(listOf("chong qing"),true,emptySet(),Stamp(5,stamp.source))
        val both = original.copy(details=mapOf(id to manual))
        assertEquals(both,both.combine(original,original,null))
        val saved = manual.withoutHistory(Stamp(6,stamp.source))
        assertTrue(saved.manual)
        assertEquals(0,saved.frequency)
        assertNull(saved.rime)
        assertEquals(listOf("chong qing"),saved.allReadings)
        assertTrue(saved.aliases("重庆").intersect(queryAliases("pinyin","zhongqing")).isEmpty())
        val history = manual.withoutPersonal(Stamp(7,stamp.source))
        assertFalse(history.manual)
        assertEquals(12,history.frequency)
        assertEquals(listOf("zhong qing"),history.allReadings)
        val removed = both.copy(details=mapOf(id to history))
        assertEquals(removed,removed.combine(both,both,null))
        assertEquals(removed,both.combine(removed,removed,null))
        assertEquals(removed,PersonalBackup.decode(removed.encode()))
    }

    @Test fun validateFilesAndDoNotApplyAnythingOnReadFailure() {
        val dir = temp.newFolder()
        snapshot(dir,"fuyao_rime","ni hao\t你好\tc=3\n")
        snapshot(dir,"wubi","ni hao\t拟好\tc=9\n")
        val backup = temp.newFile()
        RimeSyncArchive.write(dir,backup)
        val files = RimeSyncArchive.extract(backup,temp.newFolder())
        val history = ImportedHistory.read(files)
        assertEquals(1,history.entries.size)
        assertEquals("你好",history.entries.single().word)
        assertEquals(1,history.inspect().skipped)
        files.first().writeText("#@/db_name\tother\n#@/db_type\tuserdb\nni hao\t拟好\tc=18\n")
        assertThrows(Exception::class.java) { ImportedHistory.read(files) }
    }

    @Test fun nativeOrderingAndPrivacyHaveNoExtraImportedCandidateChannel() {
        val profile = KeyboardProfile("native:pinyin","拼音",model=false,learn=false)
        val raw = "nihao"
        val learned = listOf(Recall("你好",true,15,importedCount=15))
        assertEquals(0L,learned.single().used)
        assertFalse(learned.single().manual)
        assertFalse(Recall("罕见",true,1,importedCount=1).established(100))
        val base = listOf(NativeWord("拟好",5))
        fun candidates(visible: Boolean) = NativeCandidates.mergeMandarin(profile,raw,base,
            if (visible) learned else emptyList(),emptyList(),emptyList())
        assertEquals(base,candidates(false))
        val session = NativeComposition()
        raw.forEach { session.insert(it) }
        session.replace(candidates(true))
        assertEquals("你好",session.choose(session.words.first()))
        assertEquals(1,NativeCandidates.mergeMandarin(profile,raw,listOf(NativeWord("你好",5)),
            learned,emptyList(),emptyList()).size)
    }

    @Test fun progressIsBasedOnProcessedWordsAndCancellationDoesNotReachCommit() {
        val body = buildString { repeat(200) { append("ce shi\t测" + ('一'+it) + "\tc=2\n") } }
        val file = snapshot(temp.newFolder(),"pinyin",body)
        val events = mutableListOf<ImportProgress>()
        val history = ImportedHistory.read(listOf(file),events::add)
        assertEquals(200,history.inspect(progress=events::add).total)
        val merging = events.filter { it.stage == ImportStage.Merging }
        assertTrue(merging.any { it.done in 1..199 })
        assertEquals(200,merging.last().done)
        assertTrue(merging.all { it.total == 200 })
        assertThrows(CancellationException::class.java) {
            history.inspect { if (it.done >= 64) throw CancellationException() }
        }
    }

    @Test fun legacyFileMigratesAll89489RowsAndPreservesOpaqueAliases() {
        val size = 89_489
        val full = learningId("native:pinyin:ceshi")
        val fly = learningId("native:flypy:ceui")
        val nine = learningId("native:t9:23744")
        val bytes = ByteArrayOutputStream(4 + size * 90)
        DataOutputStream(bytes).use { out ->
            out.writeInt(size)
            repeat(size) { index ->
                val word = if (index == size - 1) "尾词" else "${'一' + index / 512}${'一' + index % 512}"
                out.writeUTF(word)
                out.writeInt(size-index)
                out.writeUTF(full)
                out.writeUTF(fly)
                out.writeUTF(nine)
            }
        }
        val data = bytes.toByteArray()
        val batch = ImportedHistory.decode(data)
        val result = empty.absorb(batch,stamp,500)
        assertEquals(size,result.terms.size)
        val tail = result.details.getValue(learningId("尾词"))
        assertEquals(1,tail.frequency)
        assertFalse(tail.manual)
        assertTrue(tail.readings.isEmpty())
        val item = PersonalWord(learningId("尾词"),"尾词",tail,1,0,Choice.Normal,emptySet())
        for (q in listOf("ce shi","ceui","23744")) assertTrue(item.matches(q))
        assertFalse(item.matches("ce"))
        assertTrue(tail.aliases("尾词").intersect(queryAliases("flypy","ceui")).isNotEmpty())
        assertThrows(Exception::class.java) { ImportedHistory.decode(data.copyOf(data.size-1)) }
    }

    @Test fun protectedRowsReopenOnlyWithTheirOwnIdentityAndKey() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val first = VocabularyCipher(key)
        val id = learningId("词条")
        val sealed = first.seal(id,"词条")
        assertEquals("词条",VocabularyCipher(key).open(id,sealed))
        assertFalse(sealed.contentEquals(first.seal(id,"词条")))
        assertThrows(Exception::class.java) { first.open("reading:$id",sealed) }
        sealed[sealed.lastIndex] = (sealed.last()+1).toByte()
        assertThrows(Exception::class.java) { first.open(id,sealed) }
    }
}
