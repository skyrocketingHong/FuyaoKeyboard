/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ZipSafetyTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun extract(zip: File): ExtractedPackage = extractPackage(zip, File(zip.parentFile, "staging"))

    private fun extractText(vararg entries: Pair<String, String?>): ExtractedPackage =
        extract(zipOfText(File(temp.newFolder(), "p.zip"), *entries))

    private fun assertRejected(messagePart: String, block: () -> Unit): InvalidPackageException {
        val error = runCatching(block).exceptionOrNull()
        assertTrue("expected InvalidPackageException, got $error", error is InvalidPackageException)
        val message = error!!.message ?: ""
        assertTrue("'$message' should mention '$messagePart'", message.contains(messagePart))
        return error as InvalidPackageException
    }

    @Test
    fun rejectsUnsafeEntryNames() {
        val unsafe = listOf(
            "../x", "/abs", "a\\..\\b", "C:\\x", "C:/x", "a/../b", "a b.txt", "a\tb", "a:b", "a'b", "a\"b",
            "", "..", "a/..", "a/b/../c", "./../x", "a/./../b", "//x", "a\nb"
        )
        unsafe.forEach { name ->
            val zip = zipOfText(File(temp.newFolder(), "p.zip"), "keep.txt" to "kept", name to "x")
            val staging = File(zip.parentFile, "staging")
            val error = runCatching { extractPackage(zip, staging) }.exceptionOrNull()
            assertTrue("'$name' should be rejected, got $error", error is InvalidPackageException)
            assertTrue("nothing of a rejected package is extracted ('$name')", staging.listFiles().isNullOrEmpty())
        }
    }

    @Test
    fun extractsCleanNames() {
        val extracted = extractText(
            "default.yaml" to "a",
            "lua/" to null,
            "lua/x.lua" to "b",
            "opencc/" to null,
            "cn_dicts/基础.dict.yaml" to "c"
        )
        assertEquals(listOf("cn_dicts/基础.dict.yaml", "default.yaml", "lua/x.lua"), extracted.fileEntries)
        assertEquals(listOf("cn_dicts", "default.yaml", "lua"), extracted.topLevelEntries)
        assertNull(extracted.incrementalReadme)
        assertFalse(extracted.isDiff)
    }

    @Test
    fun normalisesDotSegmentsAndIgnoresTheRootEntry() {
        val extracted = extractText(
            "./" to null,
            "./a.txt" to "a",
            "./lua//x.lua" to "b",
            "a/./b.txt" to "c"
        )
        assertEquals(listOf("a.txt", "a/b.txt", "lua/x.lua"), extracted.fileEntries)
        assertEquals(listOf("a", "a.txt", "lua"), extracted.topLevelEntries)
    }

    @Test
    fun rejectsSymlinkEntries() {
        val zip = File(temp.newFolder(), "p.zip")
        RawZip.write(zip, listOf(RawZip.unixFile("regular", "r"), RawZip.symlink("lua/link", "/etc/passwd")))
        assertRejected("Symlink") { extract(zip) }
        // a symlink that would be protected anyway still rejects the whole package
        RawZip.write(zip, listOf(RawZip.symlink("userdb/link", "../../etc")))
        assertRejected("Symlink") { extract(zip) }
    }

    @Test
    fun keepsUnixModesFromTheCentralDirectory() {
        val zip = File(temp.newFolder(), "p.zip")
        RawZip.write(
            zip,
            listOf(RawZip.unixFile("rwx", "x", 0x81ED), RawZip.symlink("link", "target"), RawZip.Entry("dos"))
        )
        assertEquals(mapOf("rwx" to 0x81ED, "link" to 0xA1FF, "dos" to 0), ZipCentralDirectory.read(zip).unixModes())
        // executables and directories made on Unix are ordinary entries; an empty directory entry has nothing to stage
        val unixDirectory = RawZip.Entry("dir/", hostSystem = 3, externalAttributes = 0x41EDL shl 16)
        RawZip.write(zip, listOf(RawZip.unixFile("script", "x", 0x81ED), unixDirectory))
        assertEquals(listOf("script"), extract(zip).fileEntries)
        assertEquals(listOf("script"), extract(zip).topLevelEntries)
    }

    @Test
    fun rejectsEntriesThatFailTheCrcCheck() {
        val zip = File(temp.newFolder(), "p.zip")
        val data = "content".toByteArray()
        RawZip.write(zip, listOf(RawZip.Entry("good.txt", data), RawZip.Entry("bad.txt", data, crc = 1234L)))
        assertRejected("CRC") { extract(zip) }
    }

    @Test
    fun rejectsEntriesWhoseContentIsShorterThanAnnounced() {
        val zip = File(temp.newFolder(), "p.zip")
        val data = "content".toByteArray()
        RawZip.write(zip, listOf(RawZip.Entry("short.txt", data, declaredSize = data.size + 1L)))
        assertTrue(runCatching { extract(zip) }.exceptionOrNull() is IOException)
    }

    @Test
    fun protectedEntriesAreNeverExtracted() {
        val protected = listOf(
            "installation.yaml", "Installation.YAML", "userdb/a.txt", "UserDB/b.txt", "foo.userdb/x",
            "LUNA.userdb/CURRENT", "dir/userdb/x", "nested/installation.yaml", "a/./userdb/y", "./x.userdb/./z"
        )
        val ordinary = listOf("keep.txt" to "kept", "userdb2/keep" to "k", "my-userdb.yaml" to "m")
        val extracted = extractText(*(protected.map { it to "p" } + ordinary).toTypedArray())
        assertEquals(listOf("keep.txt", "my-userdb.yaml", "userdb2/keep"), extracted.fileEntries)
        assertEquals(listOf("keep.txt", "my-userdb.yaml", "userdb2"), extracted.topLevelEntries)
    }

    @Test
    fun protectedPathsAreMatchedCaseInsensitively() {
        val protected = listOf(
            "installation.yaml", "INSTALLATION.YAML", "userdb", "userdb/a.txt", "a/userdb/b", "x.userdb", "x.userdb/y",
            "a/b.userdb/c", "UserDB", "A/B.USERDB"
        )
        val ordinary = listOf(
            "installation.yaml.bak", "userdb2/a", "my.userdb.yaml", "default.yaml", "userdbs/x", "a/userdbs/b"
        )
        protected.forEach { assertTrue("'$it' is protected", isProtectedPath(it)) }
        ordinary.forEach { assertFalse("'$it' is not protected", isProtectedPath(it)) }
    }

    @Test
    fun rejectsMoreThanTwentyThousandEntries() {
        val zip = File(temp.newFolder(), "p.zip")
        RawZip.write(zip, (0..20000).map { RawZip.Entry("f/$it") })
        assertRejected("entries") { extract(zip) }
    }

    @Test
    fun rejectsMoreThanOneGibOfDeclaredSize() {
        val zip = File(temp.newFolder(), "p.zip")
        RawZip.write(zip, listOf(RawZip.Entry("big.bin", ByteArray(0), declaredSize = (1L shl 30) + 1)))
        assertRejected("1 GiB") { extract(zip) }
    }

    @Test
    fun rejectsDuplicateEntries() {
        // ZipOutputStream refuses to write the same name twice, so the archive is assembled by hand
        val zip = File(temp.newFolder(), "p.zip")
        RawZip.write(zip, listOf(RawZip.Entry("a.txt", "1".toByteArray()), RawZip.Entry("a.txt", "2".toByteArray())))
        assertRejected("Duplicate") { extract(zip) }
        assertRejected("Duplicate") { extractText("a.txt" to "1", "./a.txt" to "2") }
    }

    @Test
    fun rejectsEncryptedEntries() {
        val zip = File(temp.newFolder(), "p.zip")
        RawZip.write(zip, listOf(RawZip.Entry("secret.txt", "x".toByteArray(), flags = 0x800 or 0x1)))
        assertRejected("Encrypted") { extract(zip) }
    }

    @Test
    fun rejectsFilesThatAreNotZips() {
        val garbage = File(temp.newFolder(), "p.zip").apply { writeText("PK\u0003\u0004garbage") }
        val empty = File(temp.newFolder(), "p.zip").apply { createNewFile() }
        assertTrue(runCatching { extract(garbage) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { extract(empty) }.exceptionOrNull() is IOException)
    }

    @Test
    fun readmeTurnsThePackageIntoADiff() {
        val readme = "增量包\n适用版本: 20261201 -> 20261210\n已从配置包移除:\n  - lua/old.lua\n"
        val extracted = extractText("INCREMENTAL-README.txt" to readme, "default.yaml" to "new")
        assertTrue(extracted.isDiff)
        // the README is parsed instead of being staged
        assertEquals(listOf("default.yaml"), extracted.fileEntries)
        assertEquals(listOf("default.yaml"), extracted.topLevelEntries)
        val parsed = extracted.incrementalReadme!!
        assertEquals(V1, parsed.from)
        assertEquals(V2, parsed.to)
        assertEquals(listOf("lua/old.lua"), parsed.deletions)
    }

    @Test
    fun readmeWithoutApplicableVersionIsRejected() {
        assertRejected("适用版本") {
            extractText("INCREMENTAL-README.txt" to "no version line\n", "default.yaml" to "x")
        }
        assertRejected("适用版本") {
            extractText("INCREMENTAL-README.txt" to "适用版本: 20261201 -> 20261301\n")
        }
    }

    @Test
    fun unsafeDeletionPathsRejectThePackage() {
        val readme = "INCREMENTAL-README.txt" to "适用版本: 20261201 -> 20261210\n已从配置包移除:\n"
        assertRejected("deletion list") { extractText(readme.first to readme.second + "  - ../outside\n") }
        assertRejected("deletion list") { extractText(readme.first to readme.second + "  - /etc/passwd\n") }
    }

    @Test
    fun inspectionDoesNotNeedExtraction() {
        val zip = zipOfText(File(temp.newFolder(), "p.zip"), "a.txt" to "a", "userdb/b" to "b")
        val inspection = inspectPackage(zip)
        assertFalse(inspection.isDiff)
        assertEquals(listOf("a.txt"), inspection.files.keys.toList())
        assertEquals(listOf("a.txt", "userdb/b"), inspection.central.entries.map { it.name })
    }
}
