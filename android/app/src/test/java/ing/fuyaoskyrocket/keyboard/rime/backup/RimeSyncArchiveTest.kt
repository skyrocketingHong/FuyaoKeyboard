/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.backup

import ing.fuyaoskyrocket.keyboard.rime.update.RawZip
import ing.fuyaoskyrocket.keyboard.rime.update.zipOfText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipFile

class RimeSyncArchiveTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun snapshot(name: String) =
        "# Rime user dictionary\n#@/db_name\t$name\n#@/db_type\tuserdb\n#@/tick\t1\na \t啊\tc=1\n"

    private fun backup() = temporary.root.resolve("archive.${RimeSyncArchive.EXTENSION}")

    @Test
    fun extractsSnapshotsOnlyAndNormalizesLegacyFuyaoMetadataInStaging() {
        val zip = zipOfText(
            backup(),
            "手机 (2)/fuyao_rime.userdb.txt" to snapshot("rime_ice"),
            "手机 (2)/installation.yaml" to "installation_id: desktop",
            "手机 (2)/default.custom.yaml" to "patch: {}",
            "手机 (2)/script.lua" to "ignored",
            "__MACOSX/手机 (2)/._fuyao_rime.userdb.txt" to "binary metadata",
            "电脑 A/rime_ice.userdb.txt" to snapshot("rime_ice"),
            "电脑 A/fuyao_rime.userdb.txt" to snapshot("fuyao_rime")
        )
        val original = zip.readBytes()
        val stage = temporary.newFolder()
        val snapshots = RimeSyncArchive.extract(zip, stage)
        assertEquals(3, snapshots.size)
        assertEquals(2, snapshots.map { it.parentFile }.distinct().size)
        assertEquals(3, stage.walkTopDown().count { it.isFile })
        snapshots.forEach { assertEquals(snapshot(it.name.removeSuffix(".userdb.txt")), it.readText()) }
        assertTrue(original.contentEquals(zip.readBytes()))
    }

    @Test
    fun rejectsMalformedAndRepeatedMetadataAnywhereInSnapshotAndCleansPartialResults() {
        val bad = listOf(
            snapshot("../outside"), snapshot("other"), snapshot("rime_ice") + "#@/db_name\tother\n",
            snapshot("rime_ice") + "#@/db_name\trime_ice\n", snapshot("rime_ice") + "#@/db_type\tuserdb\n",
            snapshot("rime_ice") + "#@/db_name  \tother\n", snapshot("rime_ice").replace("userdb", "tabledb"),
            snapshot("rime_ice").substringAfter("#@/db_name"), "payload without any header"
        )
        for (content in bad) {
            val stage = temporary.newFolder()
            val zip = zipOfText(
                backup(), "A/safe.userdb.txt" to snapshot("safe"), "B/rime_ice.userdb.txt" to content
            )
            assertThrows(IOException::class.java) { RimeSyncArchive.extract(zip, stage) }
            assertEquals(emptyList<String>(), stage.list()!!.toList())
        }
    }

    @Test
    fun rejectsUnsafePathsSymlinksDuplicatesAndBadCrcEvenWithAValidSnapshot() {
        val ok = RawZip.Entry("device/db.userdb.txt", snapshot("db").toByteArray())
        val bad = listOf(
            RawZip.Entry("device/../config.yaml"),
            RawZip.Entry("/absolute/db.userdb.txt"),
            RawZip.Entry("device\\windows.txt"),
            RawZip.Entry("device/deeper/n.userdb.txt"),
            RawZip.Entry("device/./x"),
            RawZip.Entry("device/x", flags = 1),
            RawZip.Entry("DEVICE/DB.userdb.txt"),
            RawZip.Entry("device"),
            RawZip.Entry("device/other.userdb.txt", snapshot("other").toByteArray(), crc = 1),
            RawZip.Entry("device/huge.userdb.txt", declaredSize = 32L.shl(20) + 1),
            RawZip.symlink("device/link", "../outside")
        )
        for (entry in bad) {
            val stage = temporary.newFolder()
            RawZip.write(backup(), listOf(ok, entry))
            assertThrows(IOException::class.java) { RimeSyncArchive.extract(backup(), stage) }
            assertTrue(stage.list()!!.isEmpty())
        }
    }

    @Test
    fun exportsOnlyOrdinarySyncFilesWithDeviceFolderAndRoundTripsTheDictionary() {
        val device = temporary.newFolder("我的电脑 (2)")
        device.resolve("default.custom.yaml").writeText("patch: {}")
        device.resolve("installation.yaml").writeText("installation_id: current")
        device.resolve("db.userdb.txt").writeText(snapshot("db"))
        device.resolve("ignored.bin").writeText("ignored")
        device.resolve(".DS_Store").writeText("ignored")
        device.resolve("nested").mkdir()
        RimeSyncArchive.write(device, backup())
        ZipFile(backup()).use { zip ->
            assertEquals(
                setOf("default.custom.yaml", "installation.yaml", "db.userdb.txt").map { "${device.name}/$it" }.toSet(),
                zip.entries().asSequence().map { it.name }.toSet()
            )
        }
        val imported = RimeSyncArchive.extract(backup(), temporary.newFolder())
        assertEquals(snapshot("db"), imported.single().readText())
        val old = backup().readBytes()
        Files.createSymbolicLink(device.resolve("link.txt").toPath(), device.resolve("installation.yaml").toPath())
        assertThrows(IOException::class.java) { RimeSyncArchive.write(device, backup()) }
        assertTrue(old.contentEquals(backup().readBytes()))
    }

    @Test
    fun validatesDeviceNameAndRejectsConfigurationOnlyArchives() {
        for (unsafe in listOf("..", ".", "", " ", "/volume", "x/y", "x\\y", "C:drive", "__MACOSX", "A\u0000")) {
            assertFalse(unsafe, RimeSyncArchive.validDeviceName(unsafe))
        }
        assertTrue(RimeSyncArchive.validDeviceName("桌面 (4)"))
        zipOfText(backup(), "device/installation.yaml" to "installation_id: current")
        assertThrows(IOException::class.java) { RimeSyncArchive.extract(backup(), temporary.newFolder()) }
    }
}
