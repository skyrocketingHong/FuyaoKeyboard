// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.nativeime.DictionaryLibrary
import ing.fuyaoskyrocket.keyboard.nativeime.Lexicon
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
    TextModel, Learning, Vocabulary, PersonalModels, Speech, Npu, Font, Emoji, Associations, KeyCalibration,
    NativeBase, Dynamic, Imported, PersonalMandarin, PersonalCantonese, PersonalJapanese, PersonalEnglish;

    fun directory(root: File) = root.resolve(name)

    companion object {
        // Old learning packets remain readable. Imported is a separately sealed v1 binary,
        // not a PersonalBackup. Existing archives may include it alongside PersonalMandarin.
        val legacy = setOf(Learning, Vocabulary, Associations)
        val restoreOnly = legacy + Imported
        val languages = mapOf(PersonalMandarin to "pinyin", PersonalCantonese to "jyutping",
            PersonalJapanese to "romaji", PersonalEnglish to "english")
        val personal = languages.keys + PersonalModels
        // Keep Dynamic as a wire identifier so unrelated sections of old archives stay readable.
        val nonExportable = restoreOnly + Dynamic
        val resources = setOf(NativeBase)
        val defaults = entries.toSet() - nonExportable - KeyCalibration
        val rime = setOf(Schemas, Dictionaries, Removed)
    }
}

@Serializable internal data class BackupManifest(
    val product: String, val format: Int, val version: String, val timestamp: Long,
    val selected: Set<BackupPart>, val sizes: Map<BackupPart, Long>,
    val counts: Map<BackupPart, Int>, val bundledNpu: Boolean
)

/** Archive names are product-relative. No absolute destination comes from the manifest. */
internal class BackupSpace(val required: Long, val available: Long) : java.io.IOException()

internal fun File.checkSpace(bytes: Long) {
    val free = usableSpace
    if (bytes > free) throw BackupSpace(bytes, free)
}

internal class PortableArchive(private val report: (TransferProgress) -> Unit) {
    private val sources = linkedMapOf<String, File>()

    fun estimate() = PartEstimate(sources.size, sources.values.sumOf { it.length() })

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

    /** Copy mutable workspace files while locked. Immutable model files may be unlinked
     * by a later update, so pin their inodes until the ZIP has been written. */
    fun snapshot(root: File, parts: Set<BackupPart>, immutable: Boolean = false) {
        for (entry in sources.entries) {
            val part = BackupPart.valueOf(entry.key.substringBefore('/'))
            if (part !in parts) continue
            val source = entry.value
            val target = root.resolve(entry.key)
            Files.createDirectories(target.parentFile!!.toPath())
            report(TransferProgress(TransferProgress.Stage.Scan, category = part))
            if (immutable && runCatching { Files.createLink(target.toPath(), source.toPath()) }.isSuccess) {
                entry.setValue(target)
                continue
            }
            val size = source.length()
            target.parentFile!!.checkSpace(size)
            Files.newInputStream(source.toPath(), NOFOLLOW_LINKS).use { input ->
                target.outputStream().use { output ->
                    var done = 0L
                    require(copy(input, output, size) {
                        done += it
                        report(TransferProgress(TransferProgress.Stage.Scan, done, size, category = part))
                    } == size)
                }
            }
            entry.setValue(target)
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
        file.parentFile!!.checkSpace(total)
        val zipFile = file.resolveSibling("payload.zip")
        try {
            var done = 0L
            ZipOutputStream(zipFile.outputStream().buffered()).use { zip ->
                zip.setLevel(1)
                zip.putNextEntry(ZipEntry(INDEX))
                zip.write(Json.encodeToString(manifest).encodeToByteArray())
                for ((name, source) in sources) {
                    val category = BackupPart.valueOf(name.substringBefore('/'))
                    zip.putNextEntry(ZipEntry(name))
                    Files.newInputStream(source.toPath(), NOFOLLOW_LINKS).use { input ->
                        val size = source.length()
                        require(copy(input, zip, size) {
                            done += it
                            report(TransferProgress(TransferProgress.Stage.Pack, done, total, category = category))
                        } == size)
                    }
                }
            }
            check(done == total && zipFile.length() in 1..LIMIT)
            ZipCentralDirectory.read(zipFile)
            file.parentFile!!.checkSpace(zipFile.length() + (1L shl 20))
            report(TransferProgress(TransferProgress.Stage.Encrypt, total = zipFile.length()))
            file.outputStream().buffered().use { output ->
                output.write(MAGIC)
                zipFile.inputStream().buffered().use {
                    protection.encrypt(it, zipFile.length().toInt(), output, PRODUCT) { bytes, length ->
                        report(TransferProgress(TransferProgress.Stage.Encrypt, bytes, length))
                    }
                }
            }
            require(file.length() <= LIMIT)
        } finally {
            zipFile.delete()
        }
    }

    internal class Inventory(
        val manifest: BackupManifest, private val payload: File,
        private val entries: List<ZipCentralDirectory.Entry>, nativeEnabled: Boolean?
    ) {
        val unsupported = buildSet {
            if (BackupPart.Dynamic in manifest.sizes) add(BackupPart.Dynamic)
            if (BackupPart.NativeBase in manifest.sizes && nativeEnabled == null) add(BackupPart.NativeBase)
        }
        val inputSources = buildSet {
            if (nativeEnabled == true) add(BackupPart.NativeBase)
            if (hasSchema()) add(BackupPart.Schemas)
        }
        fun contains(part: BackupPart, path: String) = entries.any { it.name == "${part.name}/$path" }
        fun hasInputSource(selected: Set<BackupPart>) = selected.any { it in inputSources }

        fun hasSchema() = entries.any { it.size > 0 && it.name.startsWith("Schemas/") &&
            it.name.count { c -> c == '/' } == 1 && it.name.endsWith(".schema.yaml") }

        fun extract(selected: Set<BackupPart>, report: (TransferProgress) -> Unit) {
            require(selected.isNotEmpty() && manifest.sizes.keys.containsAll(selected) && selected.none { it in unsupported })
            val files = entries.filter { BackupPart.valueOf(it.name.substringBefore('/')) in selected }
            val total = files.sumOf { it.size }
            val staging = payload.parentFile!!
            staging.checkSpace(total)
            var done = 0L
            ZipFile(payload).use { zip ->
                for (entry in files) {
                    val target = staging.resolve(entry.name)
                    val category = BackupPart.valueOf(entry.name.substringBefore('/'))
                    Files.createDirectories(target.parentFile!!.toPath())
                    Files.newOutputStream(target.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW).buffered().use { output ->
                        zip.copyEntry(entry, output) {
                            done += it
                            report(TransferProgress(TransferProgress.Stage.Check, done, total, category = category))
                        }
                    }
                }
            }
            Files.delete(payload.toPath())
        }
    }

    /** Read only the bounded manifest during preview. Reject a retired or incomplete dictionary
     * independently of the other sections. Full index validation precedes the restore transaction. */
    private fun nativeEnabled(zip: ZipFile, files: List<ZipCentralDirectory.Entry>): Boolean? {
        val prefix = "${BackupPart.NativeBase.name}/"
        val pointer = files.singleOrNull { it.name == prefix + DictionaryLibrary.MANIFEST } ?: return null
        if (pointer.size !in 1..262144 || files.any { it.size <= 0L }) return null
        val bytes = ByteArrayOutputStream()
        zip.copyEntry(pointer,bytes)
        val books = try {
            Json.decodeFromString<List<Lexicon>>(bytes.toByteArray().decodeToString(throwOnInvalidSequence = true))
        } catch (_: IllegalArgumentException) { return null }
        if (books.size !in 1..64 || books.distinctBy { it.id }.size != books.size) return null
        val indexes = books.flatMap { listOfNotNull(it.active.fileName,it.previous?.fileName) }.toSet()
        if (indexes.any { !INDEX_NAME.matches(it) } ||
            files.map { it.name.removePrefix(prefix) }.toSet() != indexes + DictionaryLibrary.MANIFEST) return null
        return books.any { it.enabled }
    }

    fun inspect(file: File, staging: File, protection: BackupProtection): Inventory {
        val zipFile = staging.resolve("payload.zip")
        staging.checkSpace(file.length())
        try {
            zipFile.outputStream().buffered().use { out ->
                protection.decrypt(file, out, PRODUCT, LIMIT.toInt(), MAGIC) { done, size ->
                    report(TransferProgress(TransferProgress.Stage.Check, done, size))
                }
            }
            val entries = ZipCentralDirectory.read(zipFile).entries
            require(entries.all { !it.isDirectory && !it.isEncrypted && !it.isSymlink &&
                it.method in listOf(ZipEntry.DEFLATED, ZipEntry.STORED) })
            require(entries.distinctBy { it.name }.size == entries.size)
            val index = entries.single { it.name == INDEX }
            require(index.size in 1..65536)
            val files = entries.filterNot { it == index }
            val groups = files.groupBy { checkPath(it.name); BackupPart.valueOf(it.name.substringBefore('/')) }
            groups[BackupPart.Imported]?.let { legacy ->
                val only = legacy.single()
                require(only.name == "Imported/data" && only.size in 1..BackupProtection.MAX_ATTACHMENT.toLong())
            }
            ZipFile(zipFile).use { zip ->
                val bytes = ByteArrayOutputStream()
                zip.copyEntry(index, bytes)
                val manifest = Json.decodeFromString<BackupManifest>(bytes.toString("UTF-8"))
                require(manifest.product == PRODUCT && manifest.format == 1 && files.isNotEmpty())
                require(manifest.selected.containsAll(groups.keys) &&
                    manifest.sizes == groups.mapValues { it.value.sumOf { entry -> entry.size } } &&
                    manifest.counts == groups.mapValues { it.value.size })
                require(files.sumOf { it.size } in 1..LIMIT)
                return Inventory(manifest, zipFile, files, nativeEnabled(zip,groups[BackupPart.NativeBase].orEmpty()))
            }
        } catch (error: Throwable) {
            zipFile.delete()
            throw error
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
        private val INDEX_NAME = Regex("[a-f0-9]{64}[.]idx")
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
