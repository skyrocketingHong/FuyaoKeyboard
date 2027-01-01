// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime.backup

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

class BackupProtectionTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun device() = temporary.newFolder().apply {
        resolve("test.userdb.txt").writeText("#@/db_name\ttest\n#@/db_type\tuserdb\na \t啊\tc=1\n")
    }
    private fun options(full: Boolean, password: String = "口令-Synthetic-fixture") =
        BackupProtection(true, true, full, password.toCharArray())

    @Test fun compatibleAndWrappedArchivesRoundTripOnlyWithTheExpectedPassword() {
        val fixture = ByteArray((1 shl 20) + 1) { it.toByte() }
        val source = device()
        for (full in listOf(false, true)) {
            val dest = temporary.root.resolve("out-$full")
            options(full).use { it.write(source, dest, temporary.newFolder(), fixture) }
            ZipFile(dest).use { zip ->
                val names = zip.entries().asSequence().map { it.name }.toList()
                assertEquals(!full, names.any { it.endsWith(".userdb.txt") })
                assertEquals(!full, names.any { it.endsWith(BackupProtection.LEARNING) })
            }
            if (!full) assertEquals(1, RimeSyncArchive.extract(dest, temporary.newFolder()).size)
            options(full).use {
                val (dictionaries, data) = it.read(dest, temporary.newFolder())
                assertArrayEquals(fixture, data)
                assertEquals(source.resolve("test.userdb.txt").readText(), dictionaries.single().readText())
            }
            assertThrows(BackupPasswordException::class.java) {
                options(full, "wrong-password").use { it.read(dest, temporary.newFolder()) }
            }
            assertThrows(BackupPasswordException::class.java) {
                options(!full).use { it.read(dest, temporary.newFolder()) }
            }
        }
    }

    @Test fun legacyLearningNeedsExplicitOptInAndDoesNotTravelBackToRime() {
        val source = device()
        val old = temporary.newFile()
        val outgoing = temporary.newFile()
        options(false).use { oldOptions ->
            oldOptions.write(source, old, temporary.newFolder(), byteArrayOf(1, 2, 3))
            oldOptions.writeArchive(source, outgoing, temporary.newFolder(), null)
        }
        BackupProtection(false, false, false, charArrayOf()).use { rimeOnly ->
            val (snapshots, ignored) = rimeOnly.readArchive<ByteArray>(old, temporary.newFolder(), skipLegacy = true) {
                error("A Rime-only restore must never unpack learning records")
            }
            assertEquals(1, snapshots.size)
            assertNull(ignored)
            assertNull(rimeOnly.read(outgoing, temporary.newFolder()).second)
        }
    }

    @Test fun rimeExportRejectsMissingLiveSnapshotsAndOmitsOrphans() {
        val root = temporary.newFolder()
        val source = device()
        val file = temporary.newFile()
        root.resolve("test.userdb").mkdir()
        source.resolve("orphan.userdb.txt").writeText("stale snapshot")
        RimeSyncArchive.write(source, file, liveRoot = root)
        assertEquals("test.userdb.txt", RimeSyncArchive.extract(file, temporary.newFolder()).single().name)
        root.resolve("missing.userdb").mkdir()
        assertThrows(IllegalArgumentException::class.java) { RimeSyncArchive.write(source, file, liveRoot = root) }
    }

    @Test fun rejectsTamperedPayloadEvenInsideAnotherValidZip() {
        val source = device()
        val dest = temporary.root.resolve("out")
        val staging = temporary.newFolder()
        options(false).use { protection ->
            protection.write(source, dest, staging, byteArrayOf(1,2,3))
            val attachment = staging.resolve(BackupProtection.LEARNING)
            val damaged = attachment.readBytes()
            damaged[damaged.lastIndex] = (damaged.last().toInt() xor 1).toByte()
            attachment.writeBytes(damaged)
            RimeSyncArchive.write(source, dest, attachment)
            assertThrows(BackupPasswordException::class.java) { protection.read(dest, temporary.newFolder()) }
        }
    }

    @Test fun legacyZipNeedsNoPasswordAndDoesNotImportLearning() {
        val source = device()
        val dest = temporary.root.resolve("out")
        RimeSyncArchive.write(source, dest)
        BackupProtection(false, false, false, charArrayOf()).use {
            val (snapshots, data) = it.read(dest, temporary.newFolder())
            assertEquals(1, snapshots.size)
            assertNull(data)
        }
    }

    @Test fun failureBeforeLearningCommitRevertsRimeAndLaterRecoveryHonorsItsReceipt() {
        val root = temporary.newFolder()
        val work = temporary.newFolder()
        val interrupted = temporary.newFolder()
        val dictionary = root.resolve("test.userdb").apply { mkdir() }.resolve("CURRENT")
        dictionary.writeText("before")
        val files = listOf(device().resolve("test.userdb.txt"))
        fun restore(file: File): Boolean {
            assertEquals("test.userdb.txt", file.name)
            dictionary.writeText("after")
            return true
        }
        assertThrows(IOException::class.java) {
            UserDictionaryTransaction.merge(root, work, files, { throw IOException("failed") }, { false }, ::restore)
        }
        assertEquals("before", dictionary.readText())
        var receipt: String? = null
        UserDictionaryTransaction.merge(root, work, files, { id ->
            assertEquals("after", dictionary.readText())
            receipt = id
            work.copyRecursively(interrupted)
        }, { it == receipt }, ::restore)
        UserDictionaryTransaction.recover(root, interrupted) { it == receipt }
        assertEquals("after", dictionary.readText())
        assertFalse(interrupted.resolve("pending").exists())
    }
}
