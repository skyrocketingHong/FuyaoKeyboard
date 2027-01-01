// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import ing.fuyaoskyrocket.keyboard.rime.backup.RimeSyncArchive
import ing.fuyaoskyrocket.keyboard.rime.historyDirectory
import java.io.File
import java.nio.file.Files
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
        assertEquals(ImportedHistory.Receipt(2, 1, 1, 3, 2), receipt)
        val encoded = initial.encode()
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
}
