/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.rime.update.InvalidPackageException
import ing.fuyaoskyrocket.keyboard.rime.update.ZipCentralDirectory
import ing.fuyaoskyrocket.keyboard.rime.update.copyEntry
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal const val CLIPBOARD_DB = "clbdb"
internal const val NATIVE_DICTIONARY_PREFERENCES = "native_dictionary_sources"

// A source URL can contain private query parameters. Neither the current XML nor its
// Android rollback copy may be sent to another device or replaced by a legacy ZIP.
private fun localSubscription(path: String) =
    path.substringBefore('/').removeSuffix(".bak") == "$NATIVE_DICTIONARY_PREFERENCES.xml"

internal enum class UserDataPart(val folder: String) {
    Settings("shared_prefs"), Databases("databases"), External("external"),
    // Older backups stored recent items outside SharedPreferences.
    Recent("recently_used")
}

internal data class TransferProgress(
    val stage: Stage, val bytes: Long = 0, val total: Long = 0, val part: UserDataPart? = null,
    val category: BackupPart? = null
) {
    enum class Stage { Sync, Scan, Pack, Encrypt, Save, Verify, Read, Check, Stop, Restore }
}

/** File operations run off the main thread. Only export and restore need the Rime workspace lock. */
internal class UserDataManager(
    private val directory: (UserDataPart) -> File,
    private val report: (TransferProgress) -> Unit
) {
    @Serializable
    data class Metadata(
        val packageName: String,
        val versionCode: Long,
        val versionName: String,
        val exportTime: Long
    )

    class WrongPackage : IOException()
    class RollbackFailed(cause: Throwable) : IOException(cause)

    data class Item(val part: UserDataPart, val path: String, val size: Long)
    data class Preview(val metadata: Metadata, val items: List<Item>, val damaged: Set<UserDataPart>) {
        val sizes = items.groupBy { it.part }.mapValues { (_, files) -> files.sumOf { it.size } }
        val available = sizes.keys - damaged
    }

    private val buffer = ByteArray(64 * 1024)

    private fun copy(input: InputStream, output: OutputStream, limit: Long, onBytes: (Int) -> Unit): Long {
        var count = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return count
            count += read
            if (count > limit) throw IOException("Backup exceeds expected size")
            output.write(buffer, 0, read)
            onBytes(read)
        }
    }

    fun transfer(input: InputStream, output: OutputStream, stage: TransferProgress.Stage, size: Long) {
        var done = 0L
        report(TransferProgress(stage, total = size))
        copy(input, output, MAX_BYTES) {
            done += it
            report(TransferProgress(stage, done, size))
        }
        if (stage == TransferProgress.Stage.Save && done != size) throw IOException("Incomplete backup")
    }

    fun export(archive: File, metadata: Metadata) {
        report(TransferProgress(TransferProgress.Stage.Scan))
        val items = mutableListOf<Item>()
        val roots = (UserDataPart.entries - UserDataPart.Recent).associateWith(directory)
        for ((part, root) in roots) {
            if (Files.notExists(root.toPath(), NOFOLLOW_LINKS)) continue
            require(Files.isDirectory(root.toPath(), NOFOLLOW_LINKS))
            root.walkTopDown().onEnter {
                require(!Files.isSymbolicLink(it.toPath()))
                true
            }.onFail { _, error -> throw error }.forEach { file ->
                if (file == root) return@forEach
                val path = file.relativeTo(root).invariantSeparatorsPath
                checkPath("${part.folder}/$path")
                if (part == UserDataPart.Settings && localSubscription(path)) return@forEach
                val isDir = Files.isDirectory(file.toPath(), NOFOLLOW_LINKS)
                require(isDir || Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
                items += Item(part, if (isDir) "$path/" else path, if (isDir) 0 else file.length())
                require(items.size + roots.size + 1 < 0xffff)
            }
        }
        val total = items.sumOf { it.size }
        require(items.any { !it.path.endsWith('/') } && total <= MAX_BYTES)
        var done = 0L
        ZipOutputStream(archive.outputStream().buffered()).use { zip ->
            for (part in roots.keys) zip.putNextEntry(ZipEntry("${part.folder}/"))
            for ((part, path, size) in items) {
                zip.putNextEntry(ZipEntry("${part.folder}/$path"))
                if (path.endsWith('/')) continue
                report(TransferProgress(TransferProgress.Stage.Pack, done, total, part))
                Files.newInputStream(roots.getValue(part).resolve(path).toPath(), NOFOLLOW_LINKS).use { input ->
                    val written = copy(input, zip, size) {
                        done += it
                        report(TransferProgress(TransferProgress.Stage.Pack, done, total, part))
                    }
                    if (written != size) throw IOException("File changed during backup")
                }
            }
            zip.putNextEntry(ZipEntry(METADATA))
            zip.write(Json.encodeToString(metadata).encodeToByteArray())
        }
        require(archive.length() <= MAX_BYTES)
        ZipCentralDirectory.read(archive)
    }

    /** Check the entire structure before extraction. A bad payload disables only its own category. */
    fun inspect(archive: File, staging: File, packageName: String): Preview {
        report(TransferProgress(TransferProgress.Stage.Check))
        val entries = ZipCentralDirectory.read(archive).entries
        val paths = mutableSetOf<String>()
        for (entry in entries) {
            val path = entry.name.removeSuffix("/")
            checkPath(path)
            require(paths.add(path) && !entry.isEncrypted && !entry.isSymlink)
            require(entry.method == ZipEntry.DEFLATED || entry.method == ZipEntry.STORED)
        }
        // Legacy backups may have a single enclosing directory.
        require(entries.isNotEmpty())
        val prefix = if (METADATA in paths) "" else entries.first().name.substringBefore('/') + "/"
        require(entries.all { it.name.startsWith(prefix) })
        val meta = requireNotNull(entries.singleOrNull { it.name == prefix + METADATA })
        require(meta.size in 1..65536)
        val files = entries.filterNot {
            val path = it.name.removePrefix(prefix)
            it.isDirectory || it == meta || path.startsWith("${UserDataPart.Settings.folder}/") &&
                localSubscription(path.substringAfter('/'))
        }
        val items = files.map { entry ->
            val path = entry.name.removePrefix(prefix)
            val folder = path.substringBefore('/')
            val part = requireNotNull(UserDataPart.entries.find { it.folder == folder })
            require('/' in path)
            Item(part, path.substringAfter('/'), entry.size)
        }
        val total = items.sumOf { it.size }
        require(items.isNotEmpty() && total <= MAX_BYTES)
        val damaged = mutableSetOf<UserDataPart>()
        val databases = items.filter { it.part == UserDataPart.Databases }.map { it.path }
        if (databases.any { it in JOURNALS } && CLIPBOARD_DB !in databases) damaged += UserDataPart.Databases
        var done = 0L
        ZipFile(archive).use { zip ->
            val bytes = ByteArrayOutputStream()
            zip.copyEntry(meta, bytes)
            val metadata = Json.decodeFromString<Metadata>(bytes.toString("UTF-8"))
            val mapped = if (metadata.packageName == packageName) items else {
                if (metadata.packageName !in IDENTITIES || packageName !in IDENTITIES) throw WrongPackage()
                items.map {
                    if (it.part == UserDataPart.Settings && it.path == "${metadata.packageName}_preferences.xml")
                        it.copy(path = "${packageName}_preferences.xml") else it
                }.also { files -> require(files.distinctBy { it.part to it.path }.size == files.size) }
            }
            for ((index, item) in mapped.withIndex()) {
                val target = staging.resolve(item.part.folder).resolve(item.path)
                Files.createDirectories(target.parentFile!!.toPath())
                report(TransferProgress(TransferProgress.Stage.Check, done, total, item.part))
                try {
                    target.outputStream().buffered().use { output ->
                        zip.copyEntry(files[index], output) {
                            done += it
                            report(TransferProgress(TransferProgress.Stage.Check, done, total, item.part))
                        }
                    }
                } catch (_: InvalidPackageException) {
                    damaged += item.part
                }
            }
            // Copying the source installation ID would make two devices share one Rime sync folder.
            return Preview(metadata, mapped.filterNot {
                it.part == UserDataPart.External && it.path.equals("data/rime/installation.yaml", ignoreCase = true)
            }, damaged)
        }
    }

    /** Preserve unrelated files. Keep originals on their own volume until every replacement succeeds. */
    fun restore(staging: File, preview: Preview, selected: Set<UserDataPart>, validate: () -> Unit = {}) {
        require(selected.isNotEmpty() && preview.available.containsAll(selected))
        val items = preview.items.filter { it.part in selected }
        val total = items.sumOf { it.size }
        var done = 0L
        report(TransferProgress(TransferProgress.Stage.Restore, total = total))
        val roots = selected.associateWith(directory)
        require(roots.values.none { Files.isSymbolicLink(it.toPath()) })
        val originals = linkedMapOf<File, File?>()
        fun preserve(target: File) {
            if (Files.notExists(target.toPath(), NOFOLLOW_LINKS)) {
                originals[target] = null
                return
            }
            require(Files.isRegularFile(target.toPath(), NOFOLLOW_LINKS))
            val old = File.createTempFile("original-", ".tmp", target.parentFile)
            try {
                Files.move(target.toPath(), old.toPath(), ATOMIC_MOVE)
            } catch (failure: IOException) {
                old.delete()
                throw failure
            }
            originals[target] = old
        }
        try {
            // SQLite must not replay the previous database's journal against a restored database.
            val databases = items.filter { it.part == UserDataPart.Databases }.map { it.path }.toSet()
            if (CLIPBOARD_DB in databases) {
                for (name in JOURNALS - databases) {
                    val sidecar = roots.getValue(UserDataPart.Databases).resolve(name)
                    if (sidecar.exists()) preserve(sidecar)
                }
            }
            for ((part, path, size) in items) {
                report(TransferProgress(TransferProgress.Stage.Restore, done, total, part))
                val source = staging.resolve(part.folder).resolve(path)
                val root = roots.getValue(part)
                val target = root.resolve(path)
                val parent = target.parentFile!!
                require(target.canonicalFile == root.canonicalFile.resolve(path))
                Files.createDirectories(parent.toPath())
                val temp = File.createTempFile("restore-", ".tmp", parent)
                try {
                    source.inputStream().use { input ->
                        temp.outputStream().use { output ->
                            val written = copy(input, output, size) {
                                done += it
                                report(TransferProgress(TransferProgress.Stage.Restore, done, total, part))
                            }
                            if (written != size) throw IOException("Incomplete staging file")
                        }
                    }
                    preserve(target)
                    Files.move(temp.toPath(), target.toPath(), ATOMIC_MOVE)
                } finally {
                    temp.delete()
                }
            }
            validate()
        } catch (failure: Throwable) {
            var failed = false
            for ((target, old) in originals.entries.reversed()) {
                try {
                    if (old == null) Files.deleteIfExists(target.toPath())
                    else Files.move(old.toPath(), target.toPath(), ATOMIC_MOVE)
                } catch (error: IOException) {
                    failed = true
                    failure.addSuppressed(error)
                }
            }
            if (failed) throw RollbackFailed(failure)
            throw failure
        }
        originals.values.forEach { it?.delete() }
    }

    private fun checkPath(path: String) {
        require(path.length <= 4096 && path.count { it == '/' } < 128)
        require(path.none { it == '\\' || it.isISOControl() })
        require(path.split('/').none { it.isEmpty() || it == "." || it == ".." })
    }

    private companion object {
        val IDENTITIES = setOf("ing.fuyaoskyrocket.keyboard", "com.baidu.input_mi")
            .flatMap { listOf(it, "$it.beta") }.toSet()
        val JOURNALS = setOf("$CLIPBOARD_DB-wal", "$CLIPBOARD_DB-shm", "$CLIPBOARD_DB-journal")
        const val METADATA = "metadata.json"
        // ZipCentralDirectory supports single-disk ZIP32. Apply the same bound in both directions.
        const val MAX_BYTES = 0xfffffffeL
    }
}
