/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files

class RimeConfigInstallerTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var rimeDir: File
    private lateinit var workDir: File
    private val installer = RimeConfigInstaller()
    private val marker: File get() = File(rimeDir, RimeConfigInstaller.VERSION_MARKER_FILE)

    @Before
    fun setUp() {
        rimeDir = temp.newFolder("rime")
        workDir = temp.newFolder("work")
    }

    /** A diff package from V1 to V2 with the given entries. */
    private fun diffZip(vararg entries: Pair<String, String?>): File = zipOfText(
        File(temp.newFolder(), "diff.zip"),
        *arrayOf<Pair<String, String?>>("INCREMENTAL-README.txt" to "适用版本: 20261201 -> 20261210\n", *entries)
    )

    private fun failedInstall(zip: File, target: RimeReleaseVersion = V2): Throwable? =
        runCatching { installer.install(zip, rimeDir, workDir, target) }.exceptionOrNull()

    private fun assertScratchIsClean() {
        assertFalse("staging is cleaned up", File(workDir, "staging").exists())
        assertFalse("the backup is dropped", File(workDir, "backup").exists())
    }

    @Test
    fun fullInstallReplacesTopLevelEntriesWholesale() {
        rimeDir.write("cn_dicts/a.txt", "old a")
        rimeDir.write("cn_dicts/stale.txt", "stale")
        File(rimeDir, "cn_dicts/empty").mkdirs()
        val keep = rimeDir.write("keep.txt", "kept")
        val keepTime = 1_000_000_000L
        assertTrue(keep.setLastModified(keepTime))
        marker.writeText("20261201")
        val zip = zipOfText(
            File(temp.root, "full.zip"),
            "cn_dicts/" to null,
            "cn_dicts/a.txt" to "new a",
            "default.yaml" to "new"
        )
        val result = installer.install(zip, rimeDir, workDir, V2)
        assertEquals("new a", File(rimeDir, "cn_dicts/a.txt").readText())
        assertFalse("a file removed upstream is gone", File(rimeDir, "cn_dicts/stale.txt").exists())
        assertFalse("an empty directory upstream is gone", File(rimeDir, "cn_dicts/empty").exists())
        assertEquals("kept", keep.readText())
        assertEquals("an unrelated entry keeps its modification time", keepTime, keep.lastModified())
        assertEquals("new", File(rimeDir, "default.yaml").readText())
        assertEquals("20261210", marker.readText())
        assertEquals(V2, RimeConfigInstaller.readLocalVersion(rimeDir))
        assertEquals(
            listOf(
                "cn_dicts", "cn_dicts/a.txt", "default.yaml",
                RimeConfigInstaller.VERSION_MARKER_FILE, "keep.txt"
            ),
            treeOf(rimeDir).keys.toList()
        )
        assertEquals(InstallResult(V2, isDiff = false, copiedFiles = 2, deletedPaths = 0), result)
        assertScratchIsClean()
    }

    @Test
    fun fullInstallLeavesProtectedAndUnrelatedEntriesAlone() {
        rimeDir.write("installation.yaml", "user installation")
        rimeDir.write("luna_pinyin.userdb/CURRENT", "db")
        rimeDir.write("userdb/textplan.txt", "plan")
        rimeDir.write("sync/backup.txt", "backup")
        val zip = zipOfText(
            File(temp.root, "full.zip"),
            "installation.yaml" to "package installation",
            "luna_pinyin.userdb/" to null,
            "luna_pinyin.userdb/CURRENT" to "package db",
            "userdb/textplan.txt" to "package plan",
            "default.yaml" to "new"
        )
        installer.install(zip, rimeDir, workDir, V2)
        assertEquals("user installation", File(rimeDir, "installation.yaml").readText())
        assertEquals("db", File(rimeDir, "luna_pinyin.userdb/CURRENT").readText())
        assertEquals("plan", File(rimeDir, "userdb/textplan.txt").readText())
        assertEquals("backup", File(rimeDir, "sync/backup.txt").readText())
        assertEquals("new", File(rimeDir, "default.yaml").readText())
    }

    @Test
    fun fullInstallKeepsProtectedPathsInsideAReplacedEntry() {
        rimeDir.write("foo/old.txt", "old")
        rimeDir.write("foo/userdb/keep.txt", "keep")
        val zip = zipOfText(File(temp.root, "full.zip"), "foo/new.txt" to "new")
        installer.install(zip, rimeDir, workDir, V2)
        assertFalse(File(rimeDir, "foo/old.txt").exists())
        assertEquals("new", File(rimeDir, "foo/new.txt").readText())
        assertEquals("keep", File(rimeDir, "foo/userdb/keep.txt").readText())
    }

    @Test
    fun defaultCustomYamlIsTouchedOnlyWhenPresent() {
        val custom = rimeDir.write("default.custom.yaml", "patch: {}")
        val untouched = rimeDir.write("default.yaml", "old")
        // present: the modification time moves at least a second ahead, even when it is "now" already
        val justNow = System.currentTimeMillis()
        assertTrue(custom.setLastModified(justNow))
        installer.install(zipOfText(File(temp.newFolder(), "a.zip"), "cn_dicts/a.txt" to "a"), rimeDir, workDir, V2)
        assertTrue(custom.lastModified() >= justNow + 1000)
        assertEquals("patch: {}", custom.readText())
        assertEquals("old", untouched.readText())

        // absent: it is not created
        val fresh = temp.newFolder("fresh")
        installer.install(
            zipOfText(File(temp.newFolder(), "b.zip"), "cn_dicts/a.txt" to "a"),
            fresh,
            temp.newFolder("work2"),
            V2
        )
        assertFalse(File(fresh, "default.custom.yaml").exists())
    }

    @Test
    fun diffInstallOverwritesFilesAndAppliesReadmeDeletions() {
        marker.writeText("20261201")
        rimeDir.write("default.yaml", "old")
        rimeDir.write("lua/old.lua", "old")
        rimeDir.write("lua/keep.lua", "kept")
        rimeDir.write("to/remove.txt", "x")
        rimeDir.write("gone/entire/dir.txt", "d")
        rimeDir.write("installation.yaml", "user")
        rimeDir.write("luna.userdb/log", "db")
        val readme = "增量更新包\r\n适用版本: 20261201 -> 20261210\r\n变更文件:\r\n  - default.yaml\r\n" +
            "已从配置包移除以下文件:\r\n  - lua/old.lua\r\n  - to/remove.txt\r\n  - gone\r\n" +
            "  - installation.yaml\r\n  - luna.userdb/log\r\n  - never/existed.txt\r\n" +
            "\r\n说明:\r\n  - not-a-deletion.txt\r\n"
        val zip = zipOfText(
            File(temp.newFolder(), "diff.zip"),
            "INCREMENTAL-README.txt" to readme,
            "lua/" to null,
            "default.yaml" to "new",
            "lua/new.lua" to "n"
        )
        val result = installer.install(zip, rimeDir, workDir, V2)
        assertEquals("new", File(rimeDir, "default.yaml").readText())
        assertFalse("listed in the README: deleted", File(rimeDir, "lua/old.lua").exists())
        assertFalse("listed in the README: deleted", File(rimeDir, "to/remove.txt").exists())
        assertFalse("a listed directory goes with its content", File(rimeDir, "gone").exists())
        assertEquals("kept", File(rimeDir, "lua/keep.lua").readText())
        assertEquals("n", File(rimeDir, "lua/new.lua").readText())
        assertTrue("directory entries are not written as files", File(rimeDir, "lua").isDirectory)
        assertFalse("an item of another section is no deletion", File(rimeDir, "not-a-deletion.txt").exists())
        assertFalse("the README itself is not installed", File(rimeDir, "INCREMENTAL-README.txt").exists())
        assertEquals(
            "a protected path listed for deletion stays",
            "user",
            File(rimeDir, "installation.yaml").readText()
        )
        assertEquals("db", File(rimeDir, "luna.userdb/log").readText())
        assertEquals("20261210", marker.readText())
        assertEquals(InstallResult(V2, isDiff = true, copiedFiles = 2, deletedPaths = 4), result)
        assertScratchIsClean()
    }

    @Test
    fun diffThatDoesNotApplyLeavesTheDirectoryUntouched() {
        marker.writeText("20261205")
        rimeDir.write("default.yaml", "old")
        val zip = diffZip("default.yaml" to "new", "lua/old.lua" to "x")
        // the installed version is not the one the diff starts from
        val before = treeOf(rimeDir)
        assertTrue(failedInstall(zip) is InvalidPackageException)
        assertEquals(before, treeOf(rimeDir))
        assertScratchIsClean()

        // the version to install is not the one the diff ends at
        marker.writeText("20261201")
        val withMarker = treeOf(rimeDir)
        assertTrue(failedInstall(zip, target = V3) is InvalidPackageException)
        assertEquals(withMarker, treeOf(rimeDir))

        // nothing is installed yet
        marker.delete()
        val withoutMarker = treeOf(rimeDir)
        assertTrue(failedInstall(zip) is InvalidPackageException)
        assertEquals(withoutMarker, treeOf(rimeDir))
        assertFalse(marker.exists())
    }

    @Test
    fun diffFileReplacesADirectoryOfTheSameName() {
        marker.writeText("20261201")
        rimeDir.write("lua/old.lua", "old")
        val zip = diffZip("lua" to "now a file")
        installer.install(zip, rimeDir, workDir, V2)
        assertTrue(File(rimeDir, "lua").isFile)
        assertEquals("now a file", File(rimeDir, "lua").readText())
    }

    @Test
    fun readmeDeletionKeepsProtectedContentInsideADirectory() {
        marker.writeText("20261201")
        rimeDir.write("old/x.txt", "x")
        rimeDir.write("old/sub/installation.yaml", "nested")
        rimeDir.write("old/luna.userdb/CURRENT", "db")
        File(rimeDir, "old/empty.userdb").mkdirs()
        val zip = zipOfText(
            File(temp.newFolder(), "diff.zip"),
            "INCREMENTAL-README.txt" to "适用版本: 20261201 -> 20261210\n已从配置包移除:\n  - old\n",
            "default.yaml" to "new"
        )
        installer.install(zip, rimeDir, workDir, V2)
        assertFalse(File(rimeDir, "old/x.txt").exists())
        assertEquals("nested", File(rimeDir, "old/sub/installation.yaml").readText())
        assertEquals("db", File(rimeDir, "old/luna.userdb/CURRENT").readText())
        assertTrue("an empty protected directory stays", File(rimeDir, "old/empty.userdb").isDirectory)
        assertEquals("new", File(rimeDir, "default.yaml").readText())
    }

    @Test
    fun fullInstallKeepsProtectedFilesInsideAReplacedEntry() {
        rimeDir.write("foo/old.txt", "old")
        rimeDir.write("foo/sub/installation.yaml", "nested")
        File(rimeDir, "foo/empty.userdb").mkdirs()
        val zip = zipOfText(File(temp.root, "full.zip"), "foo/new.txt" to "new")
        installer.install(zip, rimeDir, workDir, V2)
        assertFalse(File(rimeDir, "foo/old.txt").exists())
        assertEquals("new", File(rimeDir, "foo/new.txt").readText())
        assertEquals("nested", File(rimeDir, "foo/sub/installation.yaml").readText())
        assertTrue(File(rimeDir, "foo/empty.userdb").isDirectory)
    }

    @Test
    fun fullInstallRollsBackWhenItFailsHalfWay() {
        // `zz_conflict` cannot be replaced: it is a directory that keeps protected content,
        // while the package has a file of that name. It sorts after the entries replaced before it.
        rimeDir.write("aaa/old.txt", "old a")
        rimeDir.write("zz.txt", "old z")
        rimeDir.write("zz_conflict/old.txt", "old c")
        rimeDir.write("zz_conflict/userdb/keep.txt", "keep")
        marker.writeText("20261201")
        val before = treeOf(rimeDir)
        val zip = zipOfText(
            File(temp.root, "full.zip"),
            "aaa/new.txt" to "new a",
            "zz.txt" to "new z",
            "zz_conflict" to "a file where a directory is"
        )
        assertTrue(failedInstall(zip) is IOException)
        assertEquals(before, treeOf(rimeDir))
        assertEquals("20261201", marker.readText())
        assertScratchIsClean()
    }

    @Test
    fun diffInstallRollsBackOverwrittenAndDeletedFilesWhenItFails() {
        marker.writeText("20261201")
        rimeDir.write("a.txt", "old a")
        rimeDir.write("untouched.txt", "u")
        rimeDir.write("zz/userdb/keep.txt", "keep")
        val before = treeOf(rimeDir)
        // file entries in path order: `a.txt` is written, then `zz` fails as above
        val zip = diffZip("a.txt" to "new a", "zz" to "a file where a directory is")
        assertTrue(failedInstall(zip) is IOException)
        assertEquals("old a", File(rimeDir, "a.txt").readText())
        assertEquals(before, treeOf(rimeDir))
        assertEquals("20261201", marker.readText())
        assertScratchIsClean()
    }

    @Test
    fun rollbackRestoresTypesThatWereSwapped() {
        // `aaa` changes from a directory into a file and `bbb` from a file into a directory before `zz_conflict` fails
        rimeDir.write("aaa/x.txt", "x")
        rimeDir.write("bbb", "file")
        rimeDir.write("zz_conflict/userdb/keep.txt", "keep")
        val before = treeOf(rimeDir)
        val zip = zipOfText(
            File(temp.root, "full.zip"),
            "aaa" to "now a file",
            "bbb/y.txt" to "now a directory",
            "zz_conflict" to "a file where a directory is"
        )
        assertTrue(failedInstall(zip) is IOException)
        assertEquals(before, treeOf(rimeDir))
        assertTrue("the directory is back", File(rimeDir, "aaa").isDirectory)
        assertEquals("x", File(rimeDir, "aaa/x.txt").readText())
        assertTrue("the file is back", File(rimeDir, "bbb").isFile)
        assertEquals("file", File(rimeDir, "bbb").readText())
        assertScratchIsClean()
    }

    @Test
    fun diffInstallRollsBackWhenADirectoryIsReadOnly() {
        val locked = File(rimeDir, "locked").apply {
            mkdirs()
            write("old.txt", "old")
        }
        rimeDir.write("a.txt", "old a")
        marker.writeText("20261201")
        val before = treeOf(rimeDir)
        assumeTrue("root ignores directory permissions", !canWriteInto(locked))
        assertTrue(locked.setWritable(false))
        try {
            // file entries in path order: `a.txt` is overwritten, then `locked/new.txt` cannot be created
            val zip = diffZip("a.txt" to "new a", "locked/new.txt" to "n")
            assertTrue(failedInstall(zip) is IOException)
            assertFalse(File(locked, "new.txt").exists())
        } finally {
            locked.setWritable(true)
        }
        assertEquals("old a", File(rimeDir, "a.txt").readText())
        assertEquals(before, treeOf(rimeDir))
        assertEquals("20261201", marker.readText())
    }

    @Test
    fun sameNamedSymlinksAreReplacedByRegularFiles() {
        val outside = temp.newFolder("outside")
        outside.write("secret.txt", "secret")
        // a symlink in place of a file, and one whose target does not exist
        Files.createSymbolicLink(File(rimeDir, "linked.yaml").toPath(), File(outside, "secret.txt").toPath())
        Files.createSymbolicLink(File(rimeDir, "broken").toPath(), File(temp.root, "no-such-file").toPath())
        marker.writeText("20261201")
        val zip = diffZip("linked.yaml" to "regular", "broken" to "now a regular file", "lua/new.lua" to "x")
        installer.install(zip, rimeDir, workDir, V2)
        assertFalse(Files.isSymbolicLink(File(rimeDir, "linked.yaml").toPath()))
        assertEquals("regular", File(rimeDir, "linked.yaml").readText())
        assertEquals("now a regular file", File(rimeDir, "broken").readText())
        assertEquals("x", File(rimeDir, "lua/new.lua").readText())
        assertEquals("the link target is left alone", mapOf("secret.txt" to "secret"), treeOf(outside))
    }

    @Test
    fun diffIsNotWrittenThroughASymlinkedDirectory() {
        val outside = temp.newFolder("outside")
        outside.write("x.lua", "outside x")
        outside.write("new.txt", "outside new")
        // symlinks in place of a subdirectory and of a top-level directory
        Files.createSymbolicLink(File(rimeDir, "lua").toPath(), outside.toPath())
        Files.createSymbolicLink(File(rimeDir, "docs").toPath(), outside.toPath())
        rimeDir.write("keep.txt", "kept")
        marker.writeText("20261201")
        val before = treeOf(rimeDir)
        val zip = diffZip("lua/x.lua" to "x", "docs/new.txt" to "n")
        val error = failedInstall(zip)
        assertTrue("expected IOException, got $error", error is IOException)
        assertEquals(before, treeOf(rimeDir))
        val outsideContent = mapOf("new.txt" to "outside new", "x.lua" to "outside x")
        assertEquals("nothing is written or deleted through a link", outsideContent, treeOf(outside))
        assertScratchIsClean()
    }

    @Test
    fun fullInstallReplacesASymlinkedTopLevelEntryAndLeavesItsTargetAlone() {
        val outside = temp.newFolder("outside")
        outside.write("secret.txt", "secret")
        Files.createSymbolicLink(File(rimeDir, "docs").toPath(), outside.toPath())
        val zip = zipOfText(File(temp.root, "full.zip"), "docs/new.txt" to "n")
        installer.install(zip, rimeDir, workDir, V2)
        assertFalse(Files.isSymbolicLink(File(rimeDir, "docs").toPath()))
        assertEquals(mapOf("new.txt" to "n"), treeOf(File(rimeDir, "docs")))
        assertEquals(mapOf("secret.txt" to "secret"), treeOf(outside))
    }

    @Test
    fun rollbackRestoresSymlinksAsTheyWere() {
        val outside = temp.newFolder("outside")
        outside.write("target.txt", "t")
        Files.createSymbolicLink(File(rimeDir, "aaa").toPath(), File(outside, "target.txt").toPath())
        Files.createSymbolicLink(File(rimeDir, "bbb").toPath(), File(temp.root, "no-such-file").toPath())
        rimeDir.write("zz/userdb/keep.txt", "keep")
        marker.writeText("20261201")
        val before = treeOf(rimeDir)
        // `aaa` and `bbb` are replaced by files before `zz` fails
        val zip = zipOfText(
            File(temp.root, "full.zip"),
            "aaa" to "now a file",
            "bbb" to "now a file",
            "zz" to "a file where a directory is"
        )
        assertTrue(failedInstall(zip) is IOException)
        assertEquals(before, treeOf(rimeDir))
        assertTrue(Files.isSymbolicLink(File(rimeDir, "aaa").toPath()))
        assertTrue(Files.isSymbolicLink(File(rimeDir, "bbb").toPath()))
    }

    @Test
    fun missingRimeDirectoryIsCreated() {
        val fresh = File(temp.root, "missing/rime")
        val zip = zipOfText(
            File(temp.newFolder(), "p.zip"),
            "default.yaml" to "new",
            RimeConfigInstaller.VERSION_MARKER_FILE to "whatever"
        )
        val result = installer.install(zip, fresh, workDir, V2)
        assertTrue(fresh.isDirectory)
        assertEquals("new", File(fresh, "default.yaml").readText())
        assertEquals("20261210", File(fresh, RimeConfigInstaller.VERSION_MARKER_FILE).readText())
        assertEquals(InstallResult(V2, isDiff = false, copiedFiles = 1, deletedPaths = 0), result)
    }

    @Test
    fun interruptedInstallIsRecoveredFromDiskInANewInstaller() {
        marker.writeText(V1.toString())
        rimeDir.write("default.yaml", "original")
        rimeDir.write("cn_dicts/removed.txt", "original dictionary")
        rimeDir.write("cn_dicts/personal.userdb/data", "personal dictionary")
        val zip = zipOfText(
            File(temp.newFolder(), "full.zip"),
            "default.yaml" to "new",
            "cn_dicts/replacement.txt" to "new dictionary"
        )
        installer.prepare(zip, rimeDir, workDir, V2).recordVersion()
        rimeDir.write("concurrent.txt", "unrelated to the install")

        val freshInstaller = RimeConfigInstaller()
        val wrongRoot = temp.newFolder("another-rime-directory")
        assertTrue(runCatching { freshInstaller.recover(wrongRoot, workDir) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { freshInstaller.prepare(zip, rimeDir, workDir, V2) }.exceptionOrNull() is IOException)
        var invalidated = false
        assertTrue(freshInstaller.recover(rimeDir, workDir) { invalidated = true })
        assertTrue(invalidated)
        assertEquals(V1.toString(), marker.readText())
        assertEquals("original", File(rimeDir, "default.yaml").readText())
        assertEquals("original dictionary", File(rimeDir, "cn_dicts/removed.txt").readText())
        assertEquals("personal dictionary", File(rimeDir, "cn_dicts/personal.userdb/data").readText())
        assertEquals("unrelated to the install", File(rimeDir, "concurrent.txt").readText())
        assertFalse(File(rimeDir, "cn_dicts/replacement.txt").exists())
        assertFalse(freshInstaller.recover(rimeDir, workDir))
        assertScratchIsClean()
    }

    @Test
    fun rejectedPackageNeverTouchesTheDirectory() {
        marker.writeText("20261201")
        rimeDir.write("default.yaml", "old")
        val before = treeOf(rimeDir)
        val zip = File(temp.newFolder(), "p.zip")
        RawZip.write(zip, listOf(RawZip.symlink("default.yaml", "/etc/passwd")))
        assertTrue(failedInstall(zip) is InvalidPackageException)
        assertEquals(before, treeOf(rimeDir))
        assertScratchIsClean()
    }

    /** Whether a file can be created in [directory] once it is read-only, which is the case for root. */
    private fun canWriteInto(directory: File): Boolean {
        assertTrue(directory.setWritable(false))
        val probe = File(directory, "probe")
        return try {
            runCatching { probe.createNewFile() }.getOrDefault(false).also { probe.delete() }
        } finally {
            directory.setWritable(true)
        }
    }
}
