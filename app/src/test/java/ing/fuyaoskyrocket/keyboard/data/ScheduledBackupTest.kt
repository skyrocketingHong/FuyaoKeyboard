// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.lm.Ledger
import ing.fuyaoskyrocket.keyboard.lm.PersonalBackup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class ScheduledBackupTest {
    @get:Rule val temp = TemporaryFolder()
    private val id = "a".repeat(32)
    private val other = "b".repeat(32)
    private val checksum = "c".repeat(64)
    private fun name(n: Int) = "FuyaoKeyboard-$id-$n.fkb"

    @Test fun fingerprintsTrackSelectedContentsInsteadOfMtimeOrUnselectedData() = runBlocking {
        val root = temp.newFolder()
        val file = BackupPart.Dictionaries.directory(root).run {
            mkdir()
            resolve("fixture.userdb.txt").apply { writeText("example") }
        }
        val data = PersonalBackup(2, Ledger(), mapOf("a".repeat(24) to "样例"), emptyList(), "zh-Hans")
        val parts = setOf(BackupPart.Dictionaries, BackupPart.Vocabulary)
        suspend fun hash(value: PersonalBackup) = backupFingerprint(parts, root, mapOf(BackupPart.Vocabulary to value))
        val initial = hash(data)
        assertEquals(64,initial.length)
        assertEquals(initial,backupFingerprint(parts.reversed().toSet(), root, mapOf(BackupPart.Vocabulary to data)))
        assertNotEquals(initial, hash(data.copy(terms = emptyMap())))
        file.setLastModified(1111111111L)
        root.resolve("unrelated").writeText("ignored")
        assertEquals(initial,hash(data))
        file.writeText("changed")
        assertNotEquals(initial,hash(data))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { backupFingerprint(setOf(BackupPart.KeyCalibration),root,emptyMap()) }
        }
        Unit
    }

    @Test fun onlyMatchingOwnedReceiptsCanBePruned() = runBlocking {
        val foreign = "FuyaoKeyboard-$other-43.fkb"
        val bad = "FuyaoKeyboard-$id-../0.fkb"
        val known = linkedMapOf(name(4) to checksum, name(3) to checksum, name(2) to checksum,
            name(1) to checksum, foreign to checksum, name(0) to "", bad to checksum)
        val history = ScheduledHistory(id,TransferReport(backups = known), known.keys - name(4) + name(6))
        assertNull(history.latest)
        assertEquals(name(7),history.filename(6))
        val checked = mutableListOf<String>()
        val retained = history.retain(name(7) to checksum,2) { key, hash ->
            assertEquals(checksum,hash)
            checked += key
            if (key == name(2)) throw IOException("simulated provider failure")
            false // the provider found a different file at this name
        }
        assertEquals(listOf(name(2),name(1)), checked)
        assertEquals(listOf(name(7),name(3),name(2)), retained.keys.toList())
        val restored = ScheduledHistory(id,TransferReport(backups = retained),retained.keys)
        assertEquals(name(7),restored.latest?.key)
        assertEquals(listOf(name(7),name(3)),restored.retain(null,2) { _, _ -> true }.keys.toList())
    }

    @Test fun clockChangesDoNotRotateTheNewBackupAndCancellationIsPropagated() {
        val old = linkedMapOf(name(11) to checksum, name(10) to checksum)
        val history = ScheduledHistory(id,TransferReport(backups = old),old.keys)
        val retained = runBlocking { history.retain(name(9) to checksum,1) { _,_ -> true } }
        assertEquals(setOf(name(9)),retained.keys)
        assertThrows(CancellationException::class.java) {
            runBlocking { history.retain(null,1) { _,_ -> throw CancellationException() } }
        }
    }
}
