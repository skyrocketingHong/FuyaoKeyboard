// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.core.NativeCandidates
import ing.fuyaoskyrocket.keyboard.core.NativeComposition
import ing.fuyaoskyrocket.keyboard.nativeime.NativeWord
import ing.fuyaoskyrocket.keyboard.profiles.KeyboardProfile
import ing.fuyaoskyrocket.keyboard.rime.backup.RimeSyncArchive
import ing.fuyaoskyrocket.keyboard.rime.historyDirectory
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImportedHistoryTest {
    @get:Rule val temp = TemporaryFolder()
    private fun snapshot(dir: File, id: String, rows: String) = dir.resolve("$id.userdb.txt").apply {
        writeText("#@/db_name\t$id\n#@/db_type\tuserdb\n$rows")
    }

    @Test fun importPreservesHigherCountsAndReopensWithAllThreeMandarinKeyboards() {
        val one = snapshot(temp.newFolder(), "rime_ice",
            "ce shi \t测试\tc=8 d=1\nce shi \t侧室\tc=6\nce shi\t册式\tc=-1\nmi ma\t密码\tc=9\nbad\n")
        val two = snapshot(temp.newFolder(), "fuyao_rime", "ce'shi\t侧室\tc=10\nce shi\t测试\tc=2\n")
        val (initial, receipt) = ImportedHistory.empty.merge(listOf(one, two))
        assertEquals(ImportedHistory.Receipt(2, 0, 2, 3, 2), receipt)
        val (reverse, result) = ImportedHistory.empty.merge(listOf(two,one))
        assertEquals(receipt,result)
        val encoded = initial.encode()
        assertArrayEquals(encoded,reverse.encode())
        assertFalse(encoded.decodeToString().contains("ceshi"))
        val restored = ImportedHistory.decode(encoded)
        val (same, again) = restored.merge(listOf(one, two))
        assertSame(restored, same)
        assertEquals(ImportedHistory.Receipt(0, 0, 4, 3, 2), again)
        for ((schema, keys) in listOf("pinyin" to "ce'shi", "flypy" to "ceui", "t9" to "23744")) {
            assertEquals(listOf("侧室", "测试"), restored.lookup("native:$schema", keys) { true })
            assertEquals(listOf("测试"), restored.lookup("native:$schema", keys) { it != "侧室" })
        }
        assertTrue(restored.lookup("native:english", "ceshi") { true }.isEmpty())
        assertTrue(restored.lookup("native:pinyin", "ce") { true }.isEmpty())
        assertTrue(restored.lookup("native:pinyin", "mima") { true }.isEmpty())
        assertThrows(Exception::class.java) { ImportedHistory.decode(encoded.copyOf(encoded.size - 1)) }
    }

    @Test fun migratedFrequenciesAreUsefulAloneAndNeverStackWithLocalOrLiveHistory() {
        val file = snapshot(temp.newFolder(), "fuyao_rime", "chong qing\t重庆\tc=12\nzhong qing\t重庆\tc=4\n")
        val history = ImportedHistory.empty.merge(listOf(file)).first
        val live = FrequencyWeights.rime(listOf(file))
        val id = learningId("重庆")
        fun fit(count: Int, blocked: Set<String> = emptySet()) =
            FrequencyWeights.native(emptyList(),mapOf(id to count),blocked,imported = history)
        assertEquals(live,fit(0))
        assertEquals(live,fit(10))
        assertEquals(0,fit(0,setOf(id)).terms)
        assertEquals(kotlin.math.ln1p(17.0),FrequencyModel(1,fit(17),live).weight("native:zh-Hans","重庆"),0.0)
    }

    @Test fun onlySelectedLocalSnapshotIsReadAndBackupSkipsUnrelatedTables() {
        val root = temp.newFolder()
        val device = root.resolve("sync/selected").apply { mkdirs() }
        val meta = root.resolve("installation.yaml").apply { writeText("installation_id: \"selected\"\n") }
        snapshot(device, "fuyao_rime", "ni hao\t你好\tc=3\n")
        snapshot(device, "wubi", "ni hao\t拟好\tc=9\n")
        snapshot(root.resolve("sync/other").apply { mkdir() }, "fuyao_rime", "ni hao\t拟好\tc=3\n")
        val target = historyDirectory(root)
        assertEquals(device, target)
        val backup = temp.newFile()
        RimeSyncArchive.write(target, backup)
        val imported = ImportedHistory.empty.merge(RimeSyncArchive.extract(backup, temp.newFolder())).first
        assertEquals(listOf("你好"), imported.lookup("native:pinyin", "nihao") { true })
        meta.writeText("installation_id: ../other\n")
        assertThrows(IllegalArgumentException::class.java) { historyDirectory(root) }
        meta.writeText("installation_id: link\n")
        Files.createSymbolicLink(device.resolveSibling("link").toPath(), device.toPath())
        assertThrows(IllegalArgumentException::class.java) { historyDirectory(root) }
    }

    @Test fun invalidSnapshotCannotReplaceAWorkingIndex() {
        val folder = temp.newFolder()
        val file = snapshot(folder, "fuyao_rime", "ni hao\t你好\tc=3\n")
        val original = ImportedHistory.empty.merge(listOf(file)).first
        file.writeText("#@/db_name\tother\n#@/db_type\tuserdb\nni hao\t拟好\tc=18\n")
        assertThrows(Exception::class.java) { original.merge(listOf(file)) }
        assertEquals(listOf("你好"), original.lookup("native:pinyin", "nihao") { true })
    }

    @Test fun importedCandidatesWithoutPredictionOrLearningRespectPrivacyAndProfile() = runBlocking {
        val file = snapshot(temp.newFolder(), "fuyao_rime", "ce shi\t测试\tc=8\nce shi\t侧室\tc=12\n")
        val imported = ImportedHistory.decode(ImportedHistory.empty.merge(listOf(file)).first.encode())
        val pinyin = KeyboardProfile("native:pinyin", "测试方案", model = false, learn = false)
        val expected = listOf("侧室", "测试")
        for ((profile, raw) in listOf(pinyin to "ce'shi", pinyin.copy(method = "flypy") to "ceui",
            pinyin.copy(layout = "nine") to "23744")) {
            val base = listOf(NativeWord("册式", raw.length))
            fun candidates(
                current: KeyboardProfile = profile, personal: Boolean = true, source: ImportedHistory? = imported
            ) = NativeCandidates.mergeMandarin(current, raw, personal, source, base,
                emptyList(), emptyList(), emptyList())
            assertEquals(expected, imported.browse(raw).map { it.word })
            assertEquals(listOf("册式") + expected, candidates().map { it.text })
            assertTrue(candidates().all { it.consumed == raw.length && !it.correction })
            val composition = NativeComposition()
            raw.forEach { assertTrue(composition.insert(it)) }
            composition.replace(candidates())
            assertEquals("侧室", composition.choose(composition.words[1]))
            assertEquals(base, candidates(source = null))
            assertEquals(base, candidates(personal = false))
            assertEquals(base, candidates(profile.copy(language = "ja-JP")))
            assertEquals(base, candidates(profile.copy(outputScript = "Hant")))
            assertEquals(base, candidates(profile.copy(schemaId = "fuyao_rime")))
            val hit = NativeWord("侧室", raw.length)
            val merged = NativeCandidates.mergeMandarin(profile, raw, true, imported, listOf(hit),
                emptyList(), listOf(hit), listOf(hit))
            assertEquals(expected, merged.map { it.text })
            assertEquals(expected, NativeCandidates.mergeMandarin(profile, raw, true, imported,
                emptyList(), emptyList(), emptyList(), emptyList()).map { it.text })
        }
    }

    @Test fun browseKeepsDifferentReadingsAndRefreshesEqualSizeFrequencyUpdates() = runBlocking {
        val dir = temp.newFolder()
        val file = snapshot(dir, "fuyao_rime", "chong qing\t重庆\tc=10\nzhong qing\t重庆\tc=2\n")
        val original = ImportedHistory.empty.merge(listOf(file)).first
        assertEquals(listOf(10, 2), original.browse(" 庆 ").map { it.count })
        assertEquals(2, original.browse("").map { it.full }.distinct().size)
        snapshot(dir, "fuyao_rime", "zhong qing\t重庆\tc=32\n")
        val (updated, receipt) = original.merge(listOf(file))
        assertEquals(original.size, updated.size)
        assertNotSame(original, updated)
        assertEquals(1, receipt.updated)
        assertEquals(2, original.browse("zhongqing").single().count)
        assertEquals(32, updated.browse("ZHONG’QING").single().count)
        val merged = original.merge(ImportedHistory.decode(updated.encode())).merge(original)
        assertArrayEquals(updated.encode(), merged.encode())
        assertEquals(10, updated.browse("chong qing").single().count)
        assertEquals(listOf(32, 10), updated.browse("重庆").map { it.count })
        assertTrue(updated.browse("不存在").isEmpty())
    }

    @Test fun legacySnapshotBrowsesAll89489RowsIncludingTheLastHomophone() = runBlocking {
        // Write the v1 wire format once. Reusing three hashes deliberately saturates the IME shortlist.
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
                out.writeInt(size - index)
                out.writeUTF(full)
                out.writeUTF(fly)
                out.writeUTF(nine)
            }
        }
        val restored = ImportedHistory.decode(bytes.toByteArray())
        assertEquals(size, restored.size)
        assertEquals(size, restored.browse("").size)
        assertEquals("尾词", restored.browse("").last().word)
        assertEquals(1, restored.browse("尾词").single().count)
        assertEquals(size, restored.browse("ce shi").size)
        assertEquals("尾词", restored.browse("23744").last().word)
        val shortlist = restored.lookup("native:pinyin", "ceshi") { true }
        assertEquals(8, shortlist.size)
        assertFalse("尾词" in shortlist)
    }
}
