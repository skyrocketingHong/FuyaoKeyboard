/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.backup

import ing.fuyaoskyrocket.keyboard.rime.update.InvalidPackageException
import ing.fuyaoskyrocket.keyboard.rime.update.ZipCentralDirectory
import ing.fuyaoskyrocket.keyboard.rime.update.copyEntry
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.text.Normalizer
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Exchange Rime sync snapshots. Configuration and scripts in an incoming backup are never deployed. */
object RimeSyncArchive {
    const val EXTENSION = "fuyaokeyboardbackup"
    private const val SNAPSHOT = ".userdb.txt"
    private const val MAX_ENTRIES = 4096
    private const val MAX_BYTES = 256L shl 20
    private const val MAX_SNAPSHOT_BYTES = 32L shl 20
    private val databaseName = Regex("""[\p{L}\p{N}_][\p{L}\p{N}_.-]*""")

    fun validDeviceName(name: String): Boolean =
        validSegment(name) && !name.startsWith('.') && !name.equals("__MACOSX", ignoreCase = true)

    private fun validSegment(name: String) =
        name.isNotBlank() && name != "." && name != ".." && name.toByteArray().size <= 255 &&
            name.none { it.isISOControl() || it in "/\\:" }

    private fun invalid(message: String): Nothing = throw InvalidPackageException(message)

    /** Only validated snapshots enter the staging tree, one private directory per device. */
    fun extract(file: File, emptyStagingDir: File, onLearning: ((File) -> Unit)? = null): List<File> {
        if (file.length() > MAX_BYTES) invalid("Backup exceeds the size limit")
        require(Files.isDirectory(emptyStagingDir.toPath(), NOFOLLOW_LINKS) &&
            emptyStagingDir.list()?.isEmpty() == true) { "Expected an empty staging directory" }
        val entries = ZipCentralDirectory.read(file).entries
        if (entries.size > MAX_ENTRIES) invalid("Too many files in backup")
        val paths = mutableSetOf<String>()
        val regularFiles = mutableSetOf<String>()
        val snapshots = mutableListOf<ZipCentralDirectory.Entry>()
        var attachment: ZipCentralDirectory.Entry? = null
        var totalBytes = 0L
        for (entry in entries) {
            val name = entry.name.removeSuffix("/")
            val parts = name.split('/')
            if (parts.any { !validSegment(it) }) invalid("Invalid path in backup")
            val path = Normalizer.normalize(name, Normalizer.Form.NFC).lowercase()
            if (!paths.add(path)) invalid("Duplicate path in backup")
            val type = entry.unixMode and 0xf000
            if (entry.isEncrypted || entry.isSymlink ||
                type != 0 && type != (if (entry.isDirectory) 0x4000 else 0x8000) ||
                entry.method !in setOf(ZipEntry.STORED, ZipEntry.DEFLATED)
            ) invalid("Unsupported backup entry")
            totalBytes += entry.size
            if (totalBytes > MAX_BYTES) invalid("Backup exceeds the size limit")
            if (entry.isDirectory) continue
            regularFiles.add(path)
            if (parts.first() == "__MACOSX" || parts.last().startsWith('.')) continue
            if (parts.last().startsWith("keyboard-learning-") && name.endsWith(".bin")) {
                if (attachment != null || parts.size != 2 || !validDeviceName(parts.first()) ||
                    parts.last() != BackupProtection.LEARNING ||
                    entry.size !in 1L..BackupProtection.MAX_PACKET_ATTACHMENT.toLong()
                ) invalid("Invalid or duplicate learning attachment")
                attachment = entry
                continue
            }
            if (!name.endsWith(SNAPSHOT)) continue
            if (parts.size != 2 || !validDeviceName(parts.first())) invalid("Invalid Rime device directory")
            if (entry.size > MAX_SNAPSHOT_BYTES) invalid("Snapshot exceeds the size limit")
            validateDatabaseFilename(parts.last())
            snapshots += entry
        }
        if (snapshots.isEmpty()) invalid("Backup contains no Rime user dictionary snapshots")
        for (path in paths) {
            var slash = path.indexOf('/')
            while (slash >= 0) {
                if (path.substring(0, slash) in regularFiles) invalid("File used as directory in backup")
                slash = path.indexOf('/', slash + 1)
            }
        }

        val devices = mutableMapOf<String, File>()
        return try {
            ZipFile(file).use { zip ->
                attachment?.let { item ->
                    if (snapshots.none { it.name.substringBefore('/') == item.name.substringBefore('/') }) {
                        invalid("Learning data has no matching Rime snapshot")
                    }
                    if (onLearning != null) {
                        val temp = emptyStagingDir.resolve(BackupProtection.LEARNING)
                        try {
                            Files.newOutputStream(temp.toPath(), StandardOpenOption.CREATE_NEW).use { zip.copyEntry(item, it) }
                            onLearning(temp)
                        } finally {
                            temp.delete()
                        }
                    }
                }
                snapshots.map { entry ->
                    val dir = devices.getOrPut(entry.name.substringBefore('/')) {
                        Files.createDirectory(emptyStagingDir.resolve(devices.size.toString()).toPath()).toFile()
                    }
                    val target = dir.resolve(entry.name.substringAfter('/'))
                    Files.newOutputStream(target.toPath(), StandardOpenOption.CREATE_NEW).use { zip.copyEntry(entry, it) }
                    validateSnapshot(target)
                    target
                }
            }
        } catch (error: Throwable) {
            devices.values.forEach { it.deleteRecursively() }
            throw error
        }
    }

    /** An old export may outlive its database. Never re-import or share an orphaned snapshot. */
    internal fun localSnapshots(root: File, sync: File): List<File> =
        checkNotNull(root.listFiles()).filter { it.name.endsWith(".userdb") }.map { db ->
            require(Files.isDirectory(db.toPath(), NOFOLLOW_LINKS))
            val snapshot = sync.resolve(db.name + ".txt")
            require(Files.isRegularFile(snapshot.toPath(), NOFOLLOW_LINKS))
            snapshot
        }

    /** Export the current device's flat Rime sync directory in the same format as desktop archives. */
    fun write(deviceDir: File, output: File, attachment: File? = null, liveRoot: File? = null) {
        require(validDeviceName(deviceDir.name) && Files.isDirectory(deviceDir.toPath(), NOFOLLOW_LINKS))
        val items = deviceDir.listFiles() ?: throw IOException("Cannot read Rime sync directory")
        val current = liveRoot?.let { localSnapshots(it, deviceDir).toSet() }
        val files = items.filter { file ->
            if (Files.isSymbolicLink(file.toPath())) invalid("Links are not supported in sync directories")
            file.isFile && !file.name.startsWith('.') &&
                (file.name.endsWith(".yaml") || file.name.endsWith(".txt")) &&
                (current == null || !file.name.endsWith(SNAPSHOT) || file in current)
        }.sortedBy { it.name }
        if (attachment != null) require(Files.isRegularFile(attachment.toPath(), NOFOLLOW_LINKS) &&
            attachment.length() in 1L..BackupProtection.MAX_PACKET_ATTACHMENT.toLong())
        if (files.size + listOfNotNull(attachment).size > MAX_ENTRIES ||
            files.sumOf { it.length() } + (attachment?.length() ?: 0L) > MAX_BYTES) {
            invalid("Sync directory exceeds the size limit")
        }
        if (files.none { it.name.endsWith(SNAPSHOT) }) invalid("No Rime user dictionary snapshots to export")
        val seen = mutableSetOf<String>()
        for (file in files) {
            if (!validSegment(file.name) || !seen.add(Normalizer.normalize(file.name, Normalizer.Form.NFC).lowercase())) {
                invalid("Invalid or duplicate file name in sync directory")
            }
            if (file.name.endsWith(SNAPSHOT)) {
                if (file.length() > MAX_SNAPSHOT_BYTES) invalid("Snapshot exceeds the size limit")
                validateSnapshot(file, normalizeLegacy = false)
            }
        }
        val directory = output.absoluteFile.parentFile ?: throw IOException("Missing output directory")
        val pending = File.createTempFile("rime-sync-", ".tmp", directory)
        try {
            ZipOutputStream(pending.outputStream().buffered()).use { zip ->
                if (attachment != null) {
                    zip.putNextEntry(ZipEntry("${deviceDir.name}/${BackupProtection.LEARNING}"))
                    Files.newInputStream(attachment.toPath(), NOFOLLOW_LINKS).use { it.copyTo(zip) }
                    zip.closeEntry()
                }
                for (file in files) {
                    zip.putNextEntry(ZipEntry("${deviceDir.name}/${file.name}"))
                    Files.newInputStream(file.toPath(), NOFOLLOW_LINKS).use { input -> input.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            Files.move(pending.toPath(), output.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
    }

    internal fun validateDatabaseFilename(name: String): String {
        val id = name.removeSuffix(SNAPSHOT)
        if (!databaseName.matches(id) || ".." in id || id.endsWith('.')) invalid("Invalid Rime dictionary name")
        return id
    }

    internal fun validateLocalSnapshot(file: File): String = validateLocalSnapshot(file, null)

    /** A streaming consumer must not publish its result until the complete file has passed validation. */
    internal fun validateLocalSnapshot(file: File, visit: ((String) -> Unit)?): String {
        require(file.name.endsWith(SNAPSHOT) && Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) &&
            file.length() <= MAX_SNAPSHOT_BYTES)
        validateSnapshot(file, normalizeLegacy = false, visit = visit)
        return validateDatabaseFilename(file.name)
    }

    private fun validateSnapshot(file: File, normalizeLegacy: Boolean = true, visit: ((String) -> Unit)? = null) {
        val id = validateDatabaseFilename(file.name)
        val metadata = mutableSetOf<String>()
        var legacy = false
        Files.newBufferedReader(file.toPath()).useLines { lines ->
            lines.forEachIndexed { index, raw ->
                val line = if (index == 0) raw.removePrefix("\uFEFF") else raw
                if (line.any { it.isISOControl() && it != '\t' }) invalid("Control character in Rime snapshot")
                if (!line.startsWith("#@/")) {
                    visit?.invoke(line)
                    return@forEachIndexed
                }
                val key = line.substringBefore('\t')
                val value = line.substringAfter('\t', "")
                if (!metadata.add(key)) invalid("Duplicate Rime snapshot metadata")
                when (key) {
                    "#@/db_name" -> {
                        // Early FuyaoRime snapshots were renamed before their internal Rime ID was migrated.
                        legacy = id == "fuyao_rime" && value == "rime_ice"
                        if (!legacy && value != id) invalid("Rime dictionary name differs from its file name")
                    }
                    "#@/db_type" -> if (value != "userdb") invalid("Unsupported Rime dictionary type")
                    else -> if (key.startsWith("#@/db_name") || key.startsWith("#@/db_type")) {
                        invalid("Malformed Rime snapshot metadata")
                    }
                }
            }
        }
        if ("#@/db_name" !in metadata || "#@/db_type" !in metadata) invalid("Incomplete Rime snapshot metadata")
        if (legacy && normalizeLegacy) {
            val temporary = File.createTempFile("canonical-", ".tmp", file.parentFile)
            try {
                temporary.bufferedWriter().use { writer ->
                    Files.newBufferedReader(file.toPath()).useLines { lines ->
                        for (line in lines) {
                            writer.appendLine(
                                if (line.removePrefix("\uFEFF") == "#@/db_name\trime_ice")
                                    "#@/db_name\tfuyao_rime" else line
                            )
                        }
                    }
                }
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temporary.delete()
            }
        }
    }
}
