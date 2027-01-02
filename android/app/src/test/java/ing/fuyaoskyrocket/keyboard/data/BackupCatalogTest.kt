// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.data.BackupPart.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupCatalogTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun missingRimeIsEmptyAndPreviewDoesNotCreateAnInstallation() {
        val root = temp.root.resolve("rime")
        assertEquals(PartEstimate(), dictionaryEstimate(root))
        assertFalse(root.exists())
        assertTrue(root.mkdirs())
        root.resolve("unrelated.txt").writeText("other")
        assertEquals(PartEstimate(), dictionaryEstimate(root))
        val db = root.resolve("demo.userdb")
        assertTrue(db.mkdir())
        db.resolve("CURRENT").writeText("abc")
        assertEquals(PartEstimate(1, 3), dictionaryEstimate(root))
    }

    @Test fun invalidRimeSourceIsNotSilentlyReportedAsEmpty() {
        val root = temp.newFile("rime")
        assertThrows(IllegalArgumentException::class.java) { dictionaryEstimate(root) }
    }

    @Test fun groupsPartitionAllPartsAndToggleOnlyAvailableMembers() {
        val parts = BackupGroup.entries.flatMap { it.parts }
        assertEquals(BackupPart.entries.toSet(), parts.toSet())
        assertEquals(parts.size, parts.distinct().size)
        val catalog = BackupCatalog(mapOf(
            Settings to PartEstimate(2, 50), Speech to PartEstimate(2, 100),
            Npu to PartEstimate(status = Availability.Bundled), Clipboard to PartEstimate()
        ), 1L shl 30)
        val voice = BackupGroup.Voice.parts intersect catalog.available
        assertEquals(setOf(Speech), voice)
        val all = setOf(Settings).toggleGroup(voice)
        assertEquals(catalog.available, all)
        assertEquals(setOf(Settings), all.toggleGroup(voice))
        assertEquals(150L, catalog.bytes(all))
        assertTrue(catalog.required(all) > catalog.bytes(all))
    }

    @Test fun newExportsUseOnlyTheNativeLanguagePacketForImportedWords() {
        val catalog = BackupCatalog(mapOf(Imported to PartEstimate(1, 30), PersonalMandarin to PartEstimate(2, 100)), 4096)
        assertEquals(setOf(PersonalMandarin), catalog.available)
        assertTrue(PersonalMandarin in BackupPart.defaults)
        assertFalse(Imported in BackupPart.defaults)
        assertFalse(Imported in BackupPart.resources)
        assertTrue(Imported in BackupPart.restoreOnly)
        assertTrue(Imported in BackupGroup.Personal.parts)
        assertFalse(Imported in BackupPart.personal)
        assertFalse(Imported in BackupPart.legacy)
    }

    @Test fun privateArraysKeepSmallPayloadsReadableAndSplitLargeOnesBetweenRecords() {
        val parts = mutableListOf<String>()
        PrivateRows { name, bytes ->
            parts += name
            assertEquals("[123]", bytes.decodeToString())
        }.use { it.append("123"); it.finish() }
        val large = '"' + "a".repeat(1024 * 1024) + '"'
        PrivateRows { name, bytes ->
            parts += name
            assertTrue(bytes.size <= 8 shl 20)
            assertEquals('['.code, bytes.first().toInt())
            assertEquals(']'.code, bytes.last().toInt())
        }.use { output -> repeat(9) { output.append(large) }; output.finish() }
        assertEquals(listOf("data", "rows-0", "rows-1"), parts)
    }

    @Test fun excludeMachineStateButKeepModelOverlays() {
        assertFalse(schemaSource("sync/device/user.userdb.txt"))
        assertFalse(schemaSource("data.userdb/LOCK"))
        assertFalse(schemaSource("custom/user/data.userdb/LOCK"))
        assertFalse(schemaSource("custom/user/data.userdb.txt"))
        assertTrue(schemaSource("custom_phrase.txt"))
        assertTrue(NativeBase in BackupPart.defaults)
        assertEquals(setOf(NativeBase),BackupPart.resources)
        assertFalse(Dynamic in BackupPart.defaults)
        assertTrue(Dynamic in BackupPart.nonExportable)
        assertFalse(Dynamic in BackupCatalog(mapOf(Dynamic to PartEstimate(1,20)),4096).available)
        assertTrue((BackupPart.defaults intersect BackupPart.legacy).isEmpty())
        assertFalse(schemaSource("installation.yaml"))
        assertTrue(schemaSource("sample.schema.yaml"))
        assertFalse(modelAsset("timings.json"))
        assertTrue(modelAsset("terms-" + "0".repeat(64) + ".zip"))
    }
}
