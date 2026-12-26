/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.time.Instant
import kotlin.io.path.createDirectory
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText

class RimeFilesTest {

    private lateinit var root: Path
    private lateinit var outside: Path
    private lateinit var files: RimeFiles

    @Before
    fun setUp() {
        root = Files.createTempDirectory("rime-files-root")
        outside = Files.createTempDirectory("rime-files-outside")
        files = RimeFiles(root.toFile())
    }

    @Test
    fun onlyEnabledSchemasWithUserSourcesAndDeployedFilesCompleteSetup() {
        val enabled = listOf("fuyao_rime")
        files.write("fuyaorime-version.txt", "20261212")
        files.write("build/fuyao_rime.schema.yaml", "compiled")
        assertFalse(files.hasSchemaSource())
        assertFalse(files.hasDeployedSchema(enabled))
        files.write("fuyao_rime.schema.yaml", "")
        assertFalse(files.hasDeployedSchema(enabled))
        files.write("fuyao_rime.schema.yaml", "source")
        assertTrue(files.hasSchemaSource())
        assertFalse(files.hasDeployedSchema(listOf("other")))
        assertTrue(files.hasDeployedSchema(enabled))
        Files.delete(root.resolve("build/fuyao_rime.schema.yaml"))
        assertFalse(files.hasDeployedSchema(enabled))
        Files.createSymbolicLink(root.resolve("build/fuyao_rime.schema.yaml"), root.resolve("fuyao_rime.schema.yaml"))
        assertFalse(files.hasDeployedSchema(enabled))
    }

    @After
    fun tearDown() {
        deleteRecursively(root)
        deleteRecursively(outside)
    }

    // symbolic links are deleted, not followed
    private fun deleteRecursively(directory: Path) {
        Files.walkFileTree(directory, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, error: IOException?): FileVisitResult {
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    @Test
    fun listPutsDirectoriesFirstThenFilesByNameCaseInsensitively() {
        root.resolve("zdir").createDirectory()
        root.resolve("build").createDirectory()
        root.resolve("build/luna_pinyin.prism.bin").writeText("bin")
        root.resolve("b.yaml").writeText("b")
        root.resolve("A.txt").writeText("a")
        root.resolve("a.md").writeText("m")

        assertEquals(
            listOf("build", "zdir", "a.md", "A.txt", "b.yaml"),
            files.list().map { it.relativePath }
        )
        assertEquals(
            listOf(true, true, false, false, false),
            files.list().map { it.isDirectory }
        )
        assertEquals(listOf("build/luna_pinyin.prism.bin"), files.list("build").map { it.relativePath })
        assertEquals(3L, files.list("build").single().size)
        assertTrue(files.list("build").single().lastModified > 0L)
        assertTrue(files.list("missing").isEmpty())
    }

    @Test
    fun writeCreatesParentsAndReplacesContentByRename() {
        val target = root.resolve("build/nested/default.custom.yaml")
        files.write("build/nested/default.custom.yaml", "patch: {}")
        assertEquals("patch: {}", files.read("build/nested/default.custom.yaml"))
        assertTrue(files.exists("build/nested/default.custom.yaml"))

        // the new file takes the place of the old one by a rename, it is not rewritten in place
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("unix"))
        val inodeBefore = Files.getAttribute(target, "unix:ino")
        files.write("build/nested/default.custom.yaml", "patch:\n  schema_list: []\n")
        assertEquals("patch:\n  schema_list: []\n", files.read("build/nested/default.custom.yaml"))
        assertNotEquals(inodeBefore, Files.getAttribute(target, "unix:ino"))
        // the temporary file is gone once the write has finished
        assertEquals(listOf("default.custom.yaml"), files.list("build/nested").map { it.name })
    }

    @Test
    fun emptyContentAndRedundantSlashesAreAccepted() {
        files.write("sub//x.yml/", "")
        assertEquals("", files.read("sub/x.yml"))
        assertEquals(listOf("x.yml"), files.list("sub").map { it.name })
    }

    @Test
    fun unsafePathsAreRejected() {
        val rejected = listOf(
            " ", "/etc/passwd", "/default.yaml",
            "../default.yaml", "build/../../default.yaml", "a/..",
            "C:/default.yaml", "..\\default.yaml", "build\\default.yaml",
            "nul\u0000byte"
        )
        rejected.forEach { path ->
            assertThrows(path, IllegalArgumentException::class.java) { files.exists(path) }
            assertThrows(path, IllegalArgumentException::class.java) { files.read(path) }
            assertThrows(path, IllegalArgumentException::class.java) { files.write(path, "x") }
            assertThrows(path, IllegalArgumentException::class.java) { files.list(path) }
            assertThrows(path, IllegalArgumentException::class.java) { files.isTextFile(path) }
        }
        assertThrows(IllegalArgumentException::class.java) { files.read("") }
        assertTrue(Files.notExists(root.parent.resolve("default.yaml")))
    }

    @Test
    fun symlinksAreFollowedOnlyInsideTheRoot() {
        val secret = outside.resolve("secret.yaml")
        secret.writeText("outside")
        root.resolve("real.yaml").writeText("inside")

        Files.createSymbolicLink(root.resolve("alias.yaml"), root.resolve("real.yaml"))
        Files.createSymbolicLink(root.resolve("escape.yaml"), secret)
        Files.createSymbolicLink(root.resolve("escape-dir"), outside)

        // a link to a file inside the root is fine
        assertEquals("inside", files.read("alias.yaml"))
        assertTrue(files.isTextFile("alias.yaml"))

        // a link that resolves outside the root is rejected, whatever the operation
        assertThrows(IllegalArgumentException::class.java) { files.read("escape.yaml") }
        assertThrows(IllegalArgumentException::class.java) { files.exists("escape.yaml") }
        assertThrows(IllegalArgumentException::class.java) { files.write("escape.yaml", "x") }
        assertThrows(IllegalArgumentException::class.java) { files.read("escape-dir/secret.yaml") }
        assertThrows(IllegalArgumentException::class.java) { files.write("escape-dir/new.yaml", "x") }
        assertThrows(IllegalArgumentException::class.java) { files.list("escape-dir") }
        assertEquals(listOf("alias.yaml", "real.yaml"), files.list().map { it.name })

        // and the files outside were left alone
        assertEquals("outside", secret.readText())
        assertEquals(listOf("secret.yaml"), outside.toFile().list()!!.toList())
    }

    @Test
    fun textFilesAreRecognizedByExtensionAndSize() {
        root.resolve("a.YAML").writeText("x")
        root.resolve("b.lua").writeText("x")
        root.resolve("c.bin").writeText("x")
        root.resolve("exact.txt").writeBytes(ByteArray(1024 * 1024))
        root.resolve("big.txt").writeBytes(ByteArray(1024 * 1024 + 1))
        root.resolve("dir.txt").createDirectory()

        assertTrue(files.isTextFile("a.YAML"))
        assertTrue(files.isTextFile("b.lua"))
        assertTrue(files.isTextFile("exact.txt"))
        assertFalse(files.isTextFile("c.bin"))
        assertFalse(files.isTextFile("big.txt"))
        assertFalse(files.isTextFile("dir.txt"))
        assertFalse(files.isTextFile("missing.txt"))
    }

    @Test
    fun touchUpdatesTheModificationTimeOfAnExistingFileOnly() {
        val file = root.resolve("old.yaml")
        file.writeText("x")
        Files.setLastModifiedTime(file, FileTime.from(Instant.EPOCH))

        files.touchIfExists("old.yaml")
        assertTrue(Files.getLastModifiedTime(file).toInstant().isAfter(Instant.EPOCH.plusSeconds(1)))

        files.touchIfExists("missing.yaml")
        assertTrue(Files.notExists(root.resolve("missing.yaml")))
    }
}
