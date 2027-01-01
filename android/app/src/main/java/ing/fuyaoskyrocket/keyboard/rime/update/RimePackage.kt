/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.update

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipException
import java.util.zip.ZipFile

internal const val MAX_PACKAGE_ENTRIES = 20_000
internal const val MAX_PACKAGE_CONTENT_BYTES = 1L shl 30
internal const val MAX_PACKAGE_FILE_BYTES = MAX_PACKAGE_CONTENT_BYTES + (32L shl 20)
private const val READ_ME_MAX_BYTES = 1L shl 20
private const val ZIP_BUFFER_SIZE = 64 * 1024
private const val METHOD_STORED = 0
private const val METHOD_DEFLATE = 8

/**
 * A package broke a safety rule or failed an integrity check. Nothing was installed when [extractPackage] or
 * [RimeConfigInstaller.install] throws it.
 */
class InvalidPackageException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Whether a path holds user data that an update never writes, deletes or overwrites: anything named or inside
 * `userdb`, anything named or inside a `*.userdb` directory, and `installation.yaml`. Not case-sensitive.
 */
fun isProtectedPath(path: String): Boolean = path.split('/').any { segment ->
    segment.equals("userdb", ignoreCase = true) ||
        segment.endsWith(".userdb", ignoreCase = true) ||
        segment.equals("installation.yaml", ignoreCase = true)
}

/**
 * Normalises an entry name or README deletion path from a package into a clean relative path: `.` and empty
 * segments are dropped and a trailing `/` is removed, so `./a//b/` becomes `a/b`. The result is empty for the
 * archive root entry.
 *
 * Returns null when the name is unsafe: blank, absolute, or containing a backslash, colon, quote, whitespace,
 * control character or a `..` segment.
 */
internal fun canonicalRelativePath(name: String): String? {
    if (name.isEmpty() || name.startsWith("/")) return null
    val forbidden = name.any {
        it == '\\' || it == ':' || it == '\'' || it == '"' || it.isWhitespace() || it.isISOControl()
    }
    if (forbidden) return null
    val segments = name.split('/').filter { it.isNotEmpty() && it != "." }
    return if (segments.any { it == ".." }) null else segments.joinToString("/")
}

/** The content of an unpacked package. */
data class ExtractedPackage(
    /** Relative paths of the files written to the staging directory, in path order. */
    val fileEntries: List<String>,
    /** Names of the entries now at the top level of the staging directory. */
    val topLevelEntries: List<String>,
    /** Present for a diff package, null for a full package. */
    val incrementalReadme: IncrementalReadme?
) {
    val isDiff: Boolean get() = incrementalReadme != null
}

/** A package after every check that needs no extraction. */
class PackageInspection internal constructor(
    val central: ZipCentralDirectory,
    /** Entries that [extractPackage] writes, keyed by relative path. */
    val files: Map<String, ZipCentralDirectory.Entry>,
    val incrementalReadme: IncrementalReadme?
) {
    val isDiff: Boolean get() = incrementalReadme != null
}

/**
 * Checks the whole package without unpacking it: entry count and declared size, path safety, symlinks,
 * duplicates, and the README of a diff package.
 *
 * @throws InvalidPackageException when the package is rejected
 * @throws IOException when the file is not a readable zip archive
 */
fun inspectPackage(zip: File): PackageInspection {
    val central = ZipCentralDirectory.read(zip)
    if (central.entries.size > MAX_PACKAGE_ENTRIES) {
        throw InvalidPackageException("Package has ${central.entries.size} entries, more than $MAX_PACKAGE_ENTRIES")
    }
    val files = sortedMapOf<String, ZipCentralDirectory.Entry>()
    val paths = HashSet<String>()
    var declaredBytes = 0L
    for (entry in central.entries) {
        val path = entry.path ?: throw InvalidPackageException("Unsafe entry name in package: '${entry.name}'")
        if (entry.isEncrypted) throw InvalidPackageException("Encrypted entry in package: '${entry.name}'")
        if (entry.method != METHOD_STORED && entry.method != METHOD_DEFLATE) {
            throw InvalidPackageException("Unsupported compression method ${entry.method}: '${entry.name}'")
        }
        if (entry.isSymlink) throw InvalidPackageException("Symlink entry in package: '${entry.name}'")
        if (!entry.isDirectory) declaredBytes += entry.size
        if (path.isEmpty()) continue // the root directory entry
        // A selected folder may contain our own receipt. Only the transaction can issue one.
        if (path.substringBefore('/').equals(WanxiangReceipt.LOCAL, ignoreCase = true)) continue
        if (!paths.add(path)) throw InvalidPackageException("Duplicate entry in package: '$path'")
        if (!entry.isDirectory && path != IncrementalReadme.FILE_NAME &&
            path != RimeConfigInstaller.VERSION_MARKER_FILE && !isProtectedPath(path)
        ) {
            files[path] = entry
        }
    }
    if (declaredBytes > MAX_PACKAGE_CONTENT_BYTES) {
        throw InvalidPackageException("Package declares $declaredBytes bytes, more than 1 GiB")
    }
    val readmeEntry = central.entries.firstOrNull { !it.isDirectory && it.path == IncrementalReadme.FILE_NAME }
    val readme = if (readmeEntry == null) null else {
        if (readmeEntry.size > READ_ME_MAX_BYTES) {
            throw InvalidPackageException("${IncrementalReadme.FILE_NAME} is too large")
        }
        val text = ZipFile(zip).use { zipFile ->
            val bytes = ByteArrayOutputStream()
            zipFile.copyEntry(readmeEntry, bytes)
            bytes.toString("UTF-8")
        }
        IncrementalReadme.parse(text) ?: throw InvalidPackageException(
            "${IncrementalReadme.FILE_NAME} is unusable: it needs a 适用版本 line naming from and to, " +
                "and only safe relative paths in its deletion list"
        )
    }
    return PackageInspection(central, files, readme)
}

/**
 * Checks the package as [inspectPackage] does, then unpacks it into [stagingDir], which should be empty.
 * Every file is verified against the CRC-32 and size in the central directory while it is written. Protected
 * entries and the README are left out, so the staging directory holds exactly what may be installed.
 *
 * @throws InvalidPackageException when the package is rejected
 * @throws IOException when the archive or the staging directory cannot be read or written
 */
fun extractPackage(zip: File, stagingDir: File): ExtractedPackage {
    val inspection = inspectPackage(zip)
    Files.createDirectories(stagingDir.toPath())
    ZipFile(zip).use { zipFile ->
        for ((path, entry) in inspection.files) {
            val target = File(stagingDir, path)
            target.parentFile?.let { Files.createDirectories(it.toPath()) }
            target.outputStream().buffered().use { zipFile.copyEntry(entry, it) }
        }
    }
    val topLevelEntries = stagingDir.listFiles()?.map { it.name }?.sorted() ?: emptyList()
    return ExtractedPackage(inspection.files.keys.toList(), topLevelEntries, inspection.incrementalReadme)
}

/**
 * Streams [entry] into [output], which stays open, and returns the number of bytes.
 * @throws InvalidPackageException when the entry cannot be read or differs from its CRC-32 or size
 */
internal fun ZipFile.copyEntry(
    entry: ZipCentralDirectory.Entry, output: OutputStream, onBytes: ((Int) -> Unit)? = null
): Long {
    val jdkEntry = getEntry(entry.name)
        ?: throw InvalidPackageException("Unreadable entry, it is not in the archive: '${entry.name}'")
    val stream = try {
        getInputStream(jdkEntry)
    } catch (e: ZipException) {
        throw InvalidPackageException("Unreadable entry: '${entry.name}'", e)
    }
    val crc = CRC32()
    val checked = CheckedInputStream(stream, crc)
    val buffer = ByteArray(ZIP_BUFFER_SIZE)
    var bytes = 0L
    stream.use {
        while (true) {
            val read = try {
                checked.read(buffer)
            } catch (e: IOException) {
                throw InvalidPackageException("Unreadable entry: '${entry.name}'", e)
            }
            if (read < 0) break
            bytes += read
            if (bytes > entry.size) {
                throw InvalidPackageException("Entry exceeds its declared size: '${entry.name}'")
            }
            output.write(buffer, 0, read)
            onBytes?.invoke(read)
        }
    }
    if (bytes != entry.size || crc.value != entry.crc) {
        throw InvalidPackageException("Entry failed the CRC-32 or size check: '${entry.name}'")
    }
    return bytes
}
