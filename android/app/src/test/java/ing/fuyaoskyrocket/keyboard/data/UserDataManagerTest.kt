/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.data.TransferProgress.Stage
import ing.fuyaoskyrocket.keyboard.data.UserDataPart.Databases
import ing.fuyaoskyrocket.keyboard.data.UserDataPart.External
import ing.fuyaoskyrocket.keyboard.data.UserDataPart.Recent
import ing.fuyaoskyrocket.keyboard.data.UserDataPart.Settings
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class UserDataManagerTest {
    @get:Rule val temporary = TemporaryFolder()
    private val metadata = UserDataManager.Metadata("test.app", 1, "1.0", 123)
    private val events = mutableListOf<TransferProgress>()
    private fun root(part: UserDataPart) = temporary.root.resolve(part.folder).apply { mkdirs() }
    private val manager = UserDataManager(::root) { events += it }

    @Test
    fun roundTripReportsByteProgressAndOverwritesOnlySelectedFiles() {
        val settings = root(Settings).resolve("settings.xml").apply { writeText("saved") }
        val db = root(Databases).resolve("clbdb").apply { writeText("original") }
        val large = root(External).resolve("my theme/background").apply {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(300_000))
        }
        root(Recent).resolve("old").writeText("legacy")
        val archive = temporary.newFile()
        manager.export(archive, metadata)
        ZipFile(archive).use {
            assertTrue(it.getEntry("metadata.json") != null)
            assertTrue(it.getEntry("recently_used/old") == null)
        }
        val staging = temporary.newFolder()
        val preview = manager.inspect(archive, staging, metadata.packageName)
        assertEquals(metadata, preview.metadata)
        assertEquals(setOf(Settings, Databases, External), preview.available)
        assertEquals(300_000L, preview.sizes[External])
        large.writeText("changed")
        settings.writeText("current")
        db.writeText("newer")
        manager.restore(staging, preview, setOf(External))
        assertEquals(300_000L, large.length())
        assertEquals("current", settings.readText())
        assertEquals("newer", db.readText())
        for (stage in listOf(Stage.Pack, Stage.Check, Stage.Restore)) {
            val steps = events.filter { it.stage == stage && it.total > 0 }
            assertTrue(steps.zipWithNext().all { (a, b) -> a.bytes <= b.bytes })
            assertTrue(steps.count { it.bytes in 1 until it.total } > 2)
            assertEquals(steps.last().total, steps.last().bytes)
        }
    }

    private fun backup(vararg paths: String, prefix: String = "") = temporary.newFile().apply {
        ZipOutputStream(outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry(prefix + "metadata.json"))
            zip.write(Json.encodeToString(metadata).encodeToByteArray())
            for (path in paths) {
                val bytes = "payload-$path".encodeToByteArray()
                zip.putNextEntry(ZipEntry(prefix + path).apply {
                    method = ZipEntry.STORED
                    size = bytes.size.toLong()
                    crc = CRC32().apply { update(bytes) }.value
                })
                zip.write(bytes)
            }
        }
    }

    @Test fun nativeSubscriptionsAndTheirRollbackCopiesNeverLeaveOrReplaceTheDevice() {
        val names = listOf("$NATIVE_DICTIONARY_PREFERENCES.xml","$NATIVE_DICTIONARY_PREFERENCES.xml.bak")
        for (name in names) root(Settings).resolve(name).writeText("private")
        root(Settings).resolve("settings.xml").writeText("public")
        val file = temporary.newFile()
        manager.export(file,metadata)
        ZipFile(file).use { zip ->
            assertTrue(zip.getEntry("shared_prefs/settings.xml") != null)
            for (name in names) assertTrue(zip.getEntry("shared_prefs/$name") == null)
        }
        val staging = temporary.newFolder()
        val source = backup("shared_prefs/settings.xml","shared_prefs/${names[0]}","shared_prefs/${names[1]}",prefix="old/")
        val preview = manager.inspect(source,staging,metadata.packageName)
        assertEquals("settings.xml",preview.items.single().path)
        manager.restore(staging,preview,setOf(Settings))
        for (name in names) assertEquals("private",root(Settings).resolve(name).readText())
    }

    @Test fun legacyRestoreKeepsRimeInstallationLocal() {
        val existing = root(External).resolve("data/rime/installation.yaml")
        existing.parentFile!!.mkdirs()
        existing.writeText("installation_id: target")
        val staging = temporary.newFolder()
        val archive = backup("external/data/rime/installation.yaml", "external/data/rime/custom_phrase.txt")
        val preview = manager.inspect(archive, staging, metadata.packageName)
        manager.restore(staging, preview, setOf(External))
        assertEquals("installation_id: target", existing.readText())
        assertTrue(existing.resolveSibling("custom_phrase.txt").isFile)
    }

    @Test
    fun corruptCategoryIsBlockedButIntactLegacyCategoryCanBeImported() {
        val archive = backup("recently_used/emoji", "databases/broken", prefix = "old/")
        val bytes = archive.readBytes()
        val index = bytes.toString(Charsets.ISO_8859_1).indexOf("payload-databases/broken")
        bytes[index] = 0
        archive.writeBytes(bytes)
        val staging = temporary.newFolder()
        val preview = manager.inspect(archive, staging, metadata.packageName)
        assertEquals(setOf(Recent), preview.available)
        assertEquals(setOf(Databases), preview.damaged)
        assertThrows(IllegalArgumentException::class.java) { manager.restore(staging, preview, setOf(Databases)) }
        assertThrows(IllegalArgumentException::class.java) { manager.restore(staging, preview, emptySet()) }
        manager.restore(staging, preview, setOf(Recent))
        assertEquals("payload-recently_used/emoji", root(Recent).resolve("emoji").readText())
    }

    @Test
    fun rejectsTraversalWrongPackageAndTruncatedZipBeforeExtraction() {
        val staging = temporary.newFolder()
        for (path in listOf("external/../../outside", "external/../databases/file", "external//file",
            "external/./file", "external/\\file", "/shared_prefs/file", "unknown/file")) {
            assertThrows(IllegalArgumentException::class.java) {
                manager.inspect(backup(path), staging, metadata.packageName)
            }
        }
        val archive = backup("external/file")
        assertThrows(UserDataManager.WrongPackage::class.java) { manager.inspect(archive, staging, "other.app") }
        archive.writeBytes(archive.readBytes().dropLast(15).toByteArray())
        assertThrows(IOException::class.java) { manager.inspect(archive, staging, metadata.packageName) }
        assertTrue(staging.list()!!.isEmpty())
    }

    @Test
    fun legacyBackupRebindsPreferencesAcrossAllApplicationIdentities() {
        val identities = listOf("ing.fuyaoskyrocket.keyboard", "com.baidu.input_mi")
            .flatMap { listOf(it, "$it.beta") }
        for (source in identities) {
            root(Settings).resolve("${source}_preferences.xml").writeText("theme")
            val archive = temporary.newFile()
            manager.export(archive, metadata.copy(packageName = source))
            root(Settings).deleteRecursively()
            for (destination in identities) {
                val staging = temporary.newFolder()
                val preview = manager.inspect(archive, staging, destination)
                assertEquals("${destination}_preferences.xml", preview.items.single().path)
                assertEquals("theme", staging.resolve("shared_prefs/${destination}_preferences.xml").readText())
            }
        }
    }

    @Test
    fun failureAfterTwoWritesRollsBackReplacementsAndNewFiles() {
        val original = root(Settings).resolve("app.xml").apply { writeText("before") }
        val staging = temporary.newFolder()
        val preview = manager.inspect(backup("shared_prefs/app.xml", "external/new", "external/last"),
            staging, metadata.packageName)
        staging.resolve("external/last").delete()
        assertThrows(IOException::class.java) { manager.restore(staging, preview, preview.available) }
        assertEquals("before", original.readText())
        assertFalse(root(External).resolve("new").exists())
        assertEquals(listOf("app.xml"), root(Settings).list()!!.toList())
    }

    @Test
    fun databaseJournalsAreRestoredOnFailureAndRemovedOnSuccessfulReplacement() {
        val db = root(Databases).resolve("clbdb").apply { writeText("old") }
        val journal = root(Databases).resolve("clbdb-wal").apply { writeText("journal") }
        val staging = temporary.newFolder()
        val preview = manager.inspect(backup("databases/clbdb", "external/last"), staging, metadata.packageName)
        staging.resolve("external/last").delete()
        assertThrows(IOException::class.java) { manager.restore(staging, preview, preview.available) }
        assertEquals("old", db.readText())
        assertEquals("journal", journal.readText())
        manager.restore(staging, preview, setOf(Databases))
        assertEquals("payload-databases/clbdb", db.readText())
        assertFalse(journal.exists())
    }

    @Test
    fun streamWithUnknownSizeReportsBytesAndShortSaveFails() {
        val bytes = ByteArray(150_000)
        val output = ByteArrayOutputStream()
        manager.transfer(bytes.inputStream(), output, Stage.Read, 0)
        assertEquals(bytes.size, output.size())
        assertEquals(TransferProgress(Stage.Read, 150_000, 0), events.last())
        assertThrows(IOException::class.java) {
            manager.transfer(bytes.inputStream(), output, Stage.Save, 200_000)
        }
    }
}
