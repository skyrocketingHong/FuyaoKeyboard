// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files

class SchemaArchiveTest {
    @get:Rule val temp = TemporaryFolder()
    private val live get() = RimeFiles(temp.root.resolve("user"))
    private val archive get() = SchemaArchive(live, temp.root.resolve("archive"))

    private fun user(id: String, extra: String = ""): RimeSchemaInfo {
        live.write("$id.schema.yaml", "schema:\n  schema_id: $id\n$extra")
        return RimeSchemaInfo(id, id, "1", "", "", RimeSchemaLocation.USER)
    }

    @Test
    fun dependenciesAreProtectedWhileInstallerManifestsAndSelectionAreIgnored() {
        val items = listOf(
            user("base"), user("reverse"), user("t9", "__include: base.schema.yaml:/"),
            user("pinyin", "  dependencies:\n    - reverse\n"), user("stroke")
        )
        live.write("recipe.yaml", "install_files: >-\n  t9.schema.yaml\n  pinyin.schema.yaml")
        live.write("default.custom.yaml", "patch:\n  schema_list:\n    - schema: pinyin")
        live.write("t9.custom.yaml", "patch:\n  # pinyin.schema.yaml")
        assertEquals(setOf("t9", "pinyin"), archive.removable(items, setOf("stroke")))
    }

    @Test
    fun selectAllProtectsOneEnabledSchemaAndSkipsMissingEntries() {
        val items = listOf(user("a"), user("b"), user("c"))
        val state = RimeSchemaState.Ready(items, listOf("absent", "a", "b"), "b", 0, setOf("a", "b", "c"))
        assertEquals(setOf("a", "c"), state.selectAllRemovable())
        assertEquals(setOf("b", "c"), state.copy(current = null).selectAllRemovable())
        assertEquals(setOf("a", "c"), state.copy(removable = setOf("a", "c")).selectAllRemovable())
        assertTrue(state.copy(selected = listOf("absent")).selectAllRemovable().isEmpty())
    }

    @Test
    fun twoSourcesCanBeRemovedAndRestoredWithoutTouchingPatchesOrDictionaries() = runBlocking {
        user("a")
        user("b")
        live.write("a.custom.yaml", "patch: {}")
        live.write("a.dict.yaml", "word list")
        val databases = live.rootDir.resolve("a.userdb").apply { mkdir() }
        databases.resolve("CURRENT").writeText("private")
        var deploys = 0
        val ids = setOf("a", "b")
        archive.change(emptySet(), ids, false, false, {}, { deploys++ }, { error("unexpected rollback") })
        assertEquals(1, deploys)
        assertEquals(ids, archive.archivedIds())
        assertFalse(live.exists("a.schema.yaml"))
        assertFalse(live.exists("b.schema.yaml"))
        assertEquals("patch: {}", live.read("a.custom.yaml"))
        assertEquals("word list", live.read("a.dict.yaml"))
        assertEquals("private", databases.resolve("CURRENT").readText())
        archive.change(emptySet(), ids, true, false, {}, { deploys++ }, { error("unexpected rollback") })
        assertEquals(2, deploys)
        assertTrue(archive.archivedIds().isEmpty())
        assertTrue(live.read("a.schema.yaml").contains("schema_id: a"))
        assertTrue(live.read("b.schema.yaml").contains("schema_id: b"))
    }

    @Test
    fun failedDeploymentRestoresEntireBatchAndPreviousSelection() {
        user("a")
        user("b")
        live.write("default.custom.yaml", "old selection")
        val before = setOf("old_builtin")
        var removed = before
        var rollbacks = 0
        assertThrows(IOException::class.java) {
            runBlocking {
                archive.change(before, setOf("a", "b"), false, true, { removed = it }, {
                    removed = before + "new_builtin"
                    live.write("default.custom.yaml", "new selection")
                    live.write("user.yaml", "temporary")
                    throw IOException("deployment failed")
                }, { rollbacks++ })
            }
        }
        assertEquals(1, rollbacks)
        assertEquals(before, removed)
        assertTrue(live.exists("a.schema.yaml"))
        assertTrue(live.exists("b.schema.yaml"))
        assertFalse(live.exists("user.yaml"))
        assertEquals("old selection", live.read("default.custom.yaml"))
        assertTrue(archive.archivedIds().isEmpty())
    }

    @Test
    fun interruptedRollbackRetriesFromTheJournal() {
        user("a")
        live.write("user.yaml", "old")
        assertThrows(IOException::class.java) {
            runBlocking {
                archive.change(emptySet(), setOf("a"), false, true, { error("interrupted") }, {
                    live.write("user.yaml", "new")
                    throw IOException("deploy")
                }, {})
            }
        }
        assertTrue(archive.recover {})
        assertEquals("old", live.read("user.yaml"))
        assertTrue(live.exists("a.schema.yaml"))
        assertFalse(archive.recover {})
    }

    @Test
    fun restorationCannotOverwriteAnInstalledSchema() {
        user("a")
        runBlocking { archive.change(emptySet(), setOf("a"), false, false, {}, {}, {}) }
        live.write("a.schema.yaml", "new")
        assertThrows(IllegalStateException::class.java) {
            runBlocking { archive.change(emptySet(), setOf("a"), true, false, {}, {}, {}) }
        }
        assertEquals("new", live.read("a.schema.yaml"))
        assertEquals(setOf("a"), archive.archivedIds())
    }

    @Test
    fun linksAndPathsAreNeverMoved() {
        val original = user("a")
        val other = temp.newFile()
        live.rootDir.resolve("a.schema.yaml").delete()
        Files.createSymbolicLink(live.rootDir.resolve("a.schema.yaml").toPath(), other.toPath())
        assertTrue(archive.removable(listOf(original), emptySet()).isEmpty())
        assertThrows(IOException::class.java) {
            runBlocking { archive.change(emptySet(), setOf("a"), false, false, {}, {}, {}) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { archive.change(emptySet(), setOf("../bad"), false, false, {}, {}, {}) }
        }
        assertTrue(other.exists())
    }
}
