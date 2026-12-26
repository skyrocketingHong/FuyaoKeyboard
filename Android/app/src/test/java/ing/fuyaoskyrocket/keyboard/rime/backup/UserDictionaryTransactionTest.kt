/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files

class UserDictionaryTransactionTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun snapshot(name: String) = temporary.newFolder().resolve("$name.userdb.txt").apply {
        writeText("test snapshot")
    }

    private fun database(root: File, name: String) = root.resolve("$name.userdb").apply {
        mkdir()
        resolve("CURRENT").writeText("before")
    }

    @Test
    fun allDeviceSnapshotsMergeAndACommittedUpdateIsNotRolledBack() {
        val root = temporary.newFolder()
        val work = temporary.newFolder()
        val database = database(root, "fuyao")
        val snapshots = listOf(snapshot("fuyao"), snapshot("fuyao"))
        val seen = mutableListOf<File>()
        UserDictionaryTransaction.merge(root, work, snapshots) {
            seen += it
            database.resolve("CURRENT").appendText("+")
            true
        }
        UserDictionaryTransaction.recover(root, work)
        assertEquals(snapshots, seen)
        assertEquals("before++", database.resolve("CURRENT").readText())
        assertTrue(work.list()!!.isEmpty())
    }

    @Test
    fun failedSecondMergeRestoresPriorDatabaseAndRemovesOnlyNewOnes() {
        val root = temporary.newFolder()
        val work = temporary.newFolder()
        val database = database(root, "old")
        val unaffected = database(root, "other")
        val unrelated = root.resolve("installation.yaml").apply { writeText("unchanged") }
        assertThrows(IOException::class.java) {
            UserDictionaryTransaction.merge(root, work, listOf(snapshot("old"), snapshot("new"))) {
                if (it.name == "old.userdb.txt") {
                    database.resolve("CURRENT").writeText("mutated")
                    database.resolve("000123.ldb").writeText("new contents")
                    true
                } else {
                    database(root, "new")
                    false
                }
            }
        }
        assertEquals("before", database.resolve("CURRENT").readText())
        assertEquals(listOf("CURRENT"), database.list()!!.toList())
        assertFalse(root.resolve("new.userdb").exists())
        assertEquals("before", unaffected.resolve("CURRENT").readText())
        assertEquals("unchanged", unrelated.readText())
        assertTrue(work.list()!!.isEmpty())
    }

    @Test
    fun interruptedMergeRecoversOnceAndRejectsWrongRootOrDamagedBackup() {
        val root = temporary.newFolder()
        val work = temporary.newFolder()
        val original = database(root, "old").resolve("CURRENT")
        val abandoned = temporary.newFolder()
        UserDictionaryTransaction.merge(root, work, listOf(snapshot("old"), snapshot("new"))) {
            if (it.name == "old.userdb.txt") {
                assertTrue(work.copyRecursively(abandoned))
                original.writeText("mutated")
            } else {
                database(root, "new")
            }
            true
        }
        assertThrows(IOException::class.java) {
            UserDictionaryTransaction.recover(temporary.newFolder(), abandoned)
        }
        val privateCopy = abandoned.resolve("original/old.userdb/CURRENT")
        privateCopy.writeText("corrupt")
        assertThrows(IOException::class.java) { UserDictionaryTransaction.recover(root, abandoned) }
        assertEquals("mutated", original.readText())
        assertTrue(abandoned.resolve("pending").exists())
        privateCopy.writeText("before")
        UserDictionaryTransaction.recover(root, abandoned)
        assertEquals("before", original.readText())
        assertFalse(root.resolve("new.userdb").exists())
        original.writeText("subsequent edit")
        UserDictionaryTransaction.recover(root, abandoned)
        assertEquals("subsequent edit", original.readText())
    }

    @Test
    fun refusesLinkedDatabaseFilesBeforeCallingNativeRestore() {
        val root = temporary.newFolder()
        val work = temporary.newFolder()
        val database = database(root, "old")
        val external = temporary.newFile().apply { writeText("private") }
        Files.createSymbolicLink(database.resolve("link").toPath(), external.toPath())
        assertThrows(IOException::class.java) {
            UserDictionaryTransaction.merge(root, work, listOf(snapshot("old"))) {
                throw AssertionError("Unsafe database reached native restore")
            }
        }
        assertEquals("private", external.readText())
        assertTrue(work.list()!!.isEmpty())
    }
}
