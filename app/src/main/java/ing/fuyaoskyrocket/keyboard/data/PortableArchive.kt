// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.rime.backup.BackupProtection
import ing.fuyaoskyrocket.keyboard.rime.update.ZipCentralDirectory
import ing.fuyaoskyrocket.keyboard.rime.update.copyEntry
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal enum class BackupPart {
    Settings, Clipboard, Phrases, Themes, Schemas, Dictionaries, Removed,
    TextModel, Learning, Vocabulary, PersonalModels, Speech, Npu, Font, Emoji;

    fun directory(root: File) = root.resolve(name)
    companion object {
        val personal = setOf(Learning, Vocabulary, PersonalModels)
        val rime = setOf(Schemas, Dictionaries, Removed)
    }
}

@Serializable internal data class BackupManifest(
    val product: String, val format: Int, val version: String, val timestamp: Long,
    val selected: Set<BackupPart>, val sizes: Map<BackupPart, Long>,
    val counts: Map<BackupPart, Int>, val bundledNpu: Boolean
)

/** Archive names are product-relative. No absolute destination comes from the manifest. */
internal class PortableArchive(private val report: (TransferProgress) -> Unit) {
    private val sources = linkedMapOf<String, File>()

    fun add(part: BackupPart, file: File, path: String = file.name) {
        require(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
        val name = part.name + "/" + path
        checkPath(name)
        require(sources.put(name, file) == null && sources.size < 65533)
    }

    fun tree(part: BackupPart, root: File, include: (String) -> Boolean = { true }) {
        if (Files.notExists(root.toPath(), NOFOLLOW_LINKS)) return
        require(Files.isDirectory(root.toPath(), NOFOLLOW_LINKS))
        root.walkTopDown().onEnter {
            it == root || include(it.relativeTo(root).invariantSeparatorsPath)
        }.onFail { _, failure -> throw failure }.forEach {
            val path = it.relativeTo(root).invariantSeparatorsPath
            if (it != root && include(path)) {
                require(!Files.isSymbolicLink(it.toPath()))
                if (!it.isDirectory) add(part, it, path)
            }
        }
    }

    fun manifest(selected: Set<BackupPart>, version: String, bundledNpu: Boolean): BackupManifest {
        val groups = sources.entries.groupBy { BackupPart.valueOf(it.key.substringBefore('/')) }
        require(selected.containsAll(groups.keys))
        return BackupManifest(PRODUCT, 1, version, System.currentTimeMillis(), selected,
            groups.mapValues { (_, items) -> items.sumOf { it.value.length() } },
            groups.mapValues { it.value.size }, bundledNpu)
    }

    fun write(file: File, manifest: BackupManifest, protection: BackupProtection) {
        val total = manifest.sizes.values.sum()
        require(sources.isNotEmpty() && total in 1..LIMIT)
        val zipFile = file.resolveSibling("payload.zip")
        try {
            var done = 0L
            ZipOutputStream(zipFile.outputStream().buffered()).use { zip ->
                zip.setLevel(1)
                zip.putNextEntry(ZipEntry(INDEX))
                zip.write(Json.encodeToString(manifest).encodeToByteArray())
                for ((name, source) in sources) {
                    zip.putNextEntry(ZipEntry(name))
                    Files.newInputStream(source.toPath(), NOFOLLOW_LINKS).use { input ->
                        val size = source.length()
                        require(copy(input, zip, size) {
                            done += it
                            report(TransferProgress(TransferProgress.Stage.Pack, done, total))
                        } == size)
                    }
                }
            }
            check(done == total && zipFile.length() in 1..LIMIT)
            ZipCentralDirectory.read(zipFile)
            file.outputStream().buffered().use { output ->
                output.write(MAGIC)
                zipFile.inputStream().buffered().use {
                    protection.encrypt(it, zipFile.length().toInt(), output, PRODUCT)
                }
            }
            require(file.length() <= LIMIT)
        } finally {
            zipFile.delete()
        }
    }

    fun inspect(file: File, staging: File, protection: BackupProtection): BackupManifest {
        val zipFile = staging.resolve("payload.zip")
        val encrypted = staging.resolve("encrypted")
        try {
            file.inputStream().buffered().use { input ->
                require(input.readNBytes(MAGIC.size).contentEquals(MAGIC))
                encrypted.outputStream().use { copy(input, it, LIMIT) {} }
            }
            file.delete()
            zipFile.outputStream().buffered().use { protection.decrypt(encrypted, it, PRODUCT, LIMIT.toInt()) }
            encrypted.delete()
            val entries = ZipCentralDirectory.read(zipFile).entries
            require(entries.all { !it.isDirectory && !it.isEncrypted && !it.isSymlink &&
                it.method in listOf(ZipEntry.DEFLATED, ZipEntry.STORED) })
            require(entries.distinctBy { it.name }.size == entries.size)
            val index = entries.single { it.name == INDEX }
            require(index.size in 1..65536)
            val files = entries.filterNot { it == index }
            val groups = files.groupBy { checkPath(it.name); BackupPart.valueOf(it.name.substringBefore('/')) }
            ZipFile(zipFile).use { zip ->
                val bytes = ByteArrayOutputStream()
                zip.copyEntry(index, bytes)
                val manifest = Json.decodeFromString<BackupManifest>(bytes.toString("UTF-8"))
                require(manifest.product == PRODUCT && manifest.format == 1 && files.isNotEmpty())
                require(manifest.selected.containsAll(groups.keys) &&
                    manifest.sizes == groups.mapValues { it.value.sumOf { entry -> entry.size } } &&
                    manifest.counts == groups.mapValues { it.value.size })
                val total = files.sumOf { it.size }
                require(total in 1..LIMIT && staging.usableSpace > total)
                var done = 0L
                for (entry in files) {
                    val target = staging.resolve(entry.name)
                    Files.createDirectories(target.parentFile!!.toPath())
                    Files.newOutputStream(target.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW).buffered().use { output ->
                        zip.copyEntry(entry, output) {
                            done += it
                            report(TransferProgress(TransferProgress.Stage.Check, done, total))
                        }
                    }
                }
                return manifest
            }
        } finally {
            zipFile.delete()
            encrypted.delete()
        }
    }

    private fun copy(input: InputStream, output: OutputStream, limit: Long, progress: (Int) -> Unit): Long {
        val buffer = ByteArray(128 * 1024)
        var written = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return written
            written += count
            require(written <= limit)
            output.write(buffer, 0, count)
            progress(count)
        }
    }

    companion object {
        private const val PRODUCT = "FuyaoKeyboard/user-data/v1"
        private const val INDEX = "manifest.json"
        private const val LIMIT = 0xfffffffeL
        private val MAGIC = "FUYAOKB1".encodeToByteArray()
        fun encrypted(file: File) = file.inputStream().use { it.readNBytes(MAGIC.size).contentEquals(MAGIC) }

        private fun checkPath(path: String) {
            require('/' in path && path.length <= 4096 && path.count { it == '/' } < 128)
            require(path.none { it == '\\' || it.isISOControl() })
            require(path.split('/').none { it.isEmpty() || it == "." || it == ".." })
        }
    }
}
