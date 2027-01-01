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
        archive.add(BackupPart.Font, source, "font")
        archive.snapshot(temp.newFolder(), BackupPart.entries.toSet())
        source.writeText("changed")
        val manifest = archive.manifest(BackupPart.entries.toSet(), "27.2", false)
        assertEquals(mapOf(BackupPart.Phrases to 1, BackupPart.Font to 1), manifest.counts)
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
            val inventory = archive.inspect(file, staging, protection)
            assertEquals(manifest, inventory.manifest)
            assertFalse(staging.resolve("Phrases").exists())
            assertTrue(inventory.contains(BackupPart.Font, "font"))
            inventory.extract(setOf(BackupPart.Phrases)) {}
            assertFalse(staging.resolve("Font").exists())
            assertFalse(staging.resolve("payload.zip").exists())
            assertEquals("private term", staging.resolve("Phrases/phrases.json").readText())
        }
    }

    @Test fun firstInstallRecognizesSelectedNativePackageWithoutRime() {
        val archive = PortableArchive {}
        val file = temp.newFile()
        val parts = setOf(BackupPart.NativeBase, BackupPart.PersonalMandarin)
        archive.add(BackupPart.NativeBase, temp.newFile().apply { writeText("fixture") }, "native-base.fydict")
        BackupProtection(false, false, true, "test passphrase".toCharArray()).use { protection ->
            archive.write(file, archive.manifest(parts, "27.3", false), protection)
            val inventory = archive.inspect(file, temp.newFolder(), protection)
            assertFalse(inventory.hasSchema())
            assertTrue(inventory.hasInputSource(parts))
            assertFalse(inventory.hasInputSource(parts - BackupPart.NativeBase))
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
