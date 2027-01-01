/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime

/**
 * Plain-file access to the Rime user directory. No engine is involved.
 *
 * Every path is relative to [rootDir] and must stay inside it, symbolic links
 * included. Anything else throws [IllegalArgumentException].
 */
class RimeFiles(val rootDir: File) {

    data class Entry(
        val name: String, val relativePath: String, val isDirectory: Boolean,
        val size: Long, val lastModified: Long
    )

    /** Directories first, then files, both sorted by name (case-insensitive). An unreadable directory lists as empty. */
    fun list(relativeDir: String = ""): List<Entry> {
        val prefix = relativeDir.takeUnless { it.isEmpty() }?.let(::validate).orEmpty()
        val directory = if (prefix.isEmpty()) rootDir.canonicalFile else resolveValidated(prefix)
        val files = directory.listFiles() ?: return emptyList()
        return files.mapNotNull { file ->
            val relativePath = if (prefix.isEmpty()) file.name else "$prefix/${file.name}"
            val target = try {
                resolve(relativePath)
            } catch (_: IllegalArgumentException) {
                return@mapNotNull null
            }
            Entry(
                name = file.name,
                relativePath = relativePath,
                isDirectory = target.isDirectory,
                size = target.length(),
                lastModified = target.lastModified()
            )
        }.sortedWith(
            compareBy<Entry> { !it.isDirectory }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                .thenBy { it.name }
        )
    }

    /** Generated caches and backup folders cannot stand in for an installed source. */
    internal fun hasSchemaSource(): Boolean = rootDir.listFiles().orEmpty().any {
        it.name.endsWith(".schema.yaml") && it.name.length > ".schema.yaml".length && it.isSchemaFile()
    }

    internal fun hasDeployedSchema(enabled: List<String>): Boolean {
        val build = rootDir.resolve("build")
        if (!Files.isDirectory(build.toPath(), NOFOLLOW_LINKS)) return false
        return enabled.any { id ->
            id.isNotBlank() && '/' !in id && '\\' !in id &&
                rootDir.resolve("$id.schema.yaml").isSchemaFile() && build.resolve("$id.schema.yaml").isSchemaFile()
        }
    }

    private fun File.isSchemaFile() = Files.isRegularFile(toPath(), NOFOLLOW_LINKS) && length() > 0

    fun exists(relativePath: String): Boolean = resolve(relativePath).exists()

    /** Extension in {yaml, yml, txt, lua, json, py, md, conf, csv} and at most 1 MiB. */
    fun isTextFile(relativePath: String): Boolean {
        val file = resolve(relativePath)
        return canEdit(relativePath) &&
            file.isFile && file.length() <= MAX_TEXT_FILE_BYTES
    }

    /** Also true for a supported file path that is ready to be created. */
    fun canEdit(relativePath: String): Boolean = resolve(relativePath).extension.lowercase() in TEXT_EXTENSIONS

    /** UTF-8 text with the same bounds as [isTextFile]. */
    fun read(relativePath: String): String {
        if (!isTextFile(relativePath)) {
            throw IOException("Not a supported text file")
        }
        val target = resolve(relativePath)
        val bytes = target.inputStream().buffered().use { it.readNBytes(MAX_TEXT_FILE_BYTES + 1) }
        if (bytes.size > MAX_TEXT_FILE_BYTES) {
            throw IOException("The file exceeds 1 MiB")
        }
        return bytes.decodeToString(throwOnInvalidSequence = true)
    }

    /**
     * Creates missing parent directories. The content goes to a temporary file
     * in the same directory first, which is then renamed over the target.
     */
    fun write(relativePath: String, content: String) {
        val target = resolve(relativePath)
        val bytes = content.toByteArray(Charsets.UTF_8)
        if (!canEdit(relativePath) || bytes.size > MAX_TEXT_FILE_BYTES) {
            throw IOException("The file must be supported text of at most 1 MiB")
        }
        val directory = target.parentFile ?: throw IOException("File has no parent directory: $target")
        directory.mkdirs()
        val temporary = File.createTempFile(target.name + ".", ".tmp", directory)
        try {
            temporary.writeBytes(bytes)
            Files.move(
                temporary.toPath(), target.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE
            )
        } finally {
            temporary.delete()
        }
    }

    /** Sets the modification time to now when the file exists. */
    fun touchIfExists(relativePath: String) {
        val file = resolve(relativePath)
        if (file.exists()) {
            Files.setLastModifiedTime(file.toPath(), FileTime.fromMillis(System.currentTimeMillis()))
        }
    }

    private fun resolve(relativePath: String): File = resolveValidated(validate(relativePath))

    /**
     * Resolves a validated path, following symbolic links. The result must stay
     * inside the canonical root, otherwise the entry is rejected.
     */
    private fun resolveValidated(normalizedPath: String): File {
        val root = rootDir.canonicalFile
        val target = File(root, normalizedPath).canonicalFile
        if (!target.path.startsWith(root.path + File.separator)) {
            throw IllegalArgumentException("Path leaves the Rime directory: $normalizedPath")
        }
        return target
    }

    /**
     * Checks a path and returns it in normalized form (`a/b`).
     * Blank paths, NUL bytes, backslashes, absolute paths and `..` are rejected.
     */
    private fun validate(relativePath: String): String {
        fun reject(reason: String): Nothing = throw IllegalArgumentException("$reason: $relativePath")
        if (relativePath.isBlank()) {
            reject("Path is blank")
        }
        if ('\u0000' in relativePath) {
            reject("Path contains a NUL byte")
        }
        if ('\\' in relativePath) {
            reject("Path contains a backslash")
        }
        if (relativePath.startsWith("/")) {
            reject("Path is absolute")
        }
        val segments = relativePath.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.isEmpty()) {
            reject("Path is blank")
        }
        // a drive letter makes the path absolute on Windows
        if (WINDOWS_DRIVE.containsMatchIn(segments.first())) {
            reject("Path is absolute")
        }
        if (".." in segments) {
            reject("Path contains '..'")
        }
        return segments.joinToString("/")
    }

    private companion object {
        const val MAX_TEXT_FILE_BYTES = 1024 * 1024
        val TEXT_EXTENSIONS = setOf("yaml", "yml", "txt", "lua", "json", "py", "md", "conf", "csv")
        val WINDOWS_DRIVE = Regex("^[a-zA-Z]:")
    }
}
