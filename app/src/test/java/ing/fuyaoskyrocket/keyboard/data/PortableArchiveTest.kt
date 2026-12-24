// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.rime.backup.BackupProtection
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PortableArchiveTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun authenticatedCrossPackageArchiveAndInventory() {
        val archive = PortableArchive {}
        val source = temp.newFile().apply { writeText("private term") }
        val file = temp.newFile()
        assertThrows(IllegalArgumentException::class.java) { archive.add(BackupPart.Font, source, "../escape") }
        archive.add(BackupPart.Phrases, source, "phrases.json")
        val manifest = archive.manifest(BackupPart.entries.toSet(), "27.2", false)
        assertEquals(mapOf(BackupPart.Phrases to 1), manifest.counts)
        BackupProtection(false, false, true, "test passphrase".toCharArray()).use { protection ->
            archive.write(file, manifest, protection)
            assertTrue(PortableArchive.encrypted(file))
            assertFalse(file.readBytes().decodeToString().contains("private term"))
            val bad = temp.newFile().apply {
                writeBytes(file.readBytes().apply { this[lastIndex] = (last().toInt() xor 1).toByte() })
            }
            val staging = temp.newFolder()
            assertThrows(Exception::class.java) { archive.inspect(bad, staging, protection) }
            assertTrue(staging.list()!!.isEmpty())
            assertEquals(manifest, archive.inspect(file, staging, protection))
            assertEquals("private term", staging.resolve("Phrases/phrases.json").readText())
        }
    }

    @Test fun failureAndInterruptedPublicationRecoverWholeDirectories() {
        val root = temp.newFolder().canonicalFile
        val target = root.resolve("target").apply { mkdir(); resolve("old").writeText("old") }
        val fresh = root.resolve("fresh")
        val source = temp.newFolder().apply { resolve("new").writeText("new") }
        val tx = RestoreTransaction(root)
        tx.put(target, source)
        tx.put(fresh, source)
        assertThrows(IllegalStateException::class.java) { tx.apply({ false }) { error("failed") } }
        assertTrue(target.resolve("old").isFile)
        assertFalse(fresh.exists())
        tx.apply({ false }) {}
        assertTrue(target.resolve("new").isFile)
        assertTrue(fresh.resolve("new").isFile)
        assertFalse(target.resolve("old").exists())
    }
}
