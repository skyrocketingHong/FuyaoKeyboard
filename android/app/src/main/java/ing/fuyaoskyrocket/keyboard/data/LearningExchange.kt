// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import android.net.Uri
import ing.fuyaoskyrocket.keyboard.input.voice.digest
import ing.fuyaoskyrocket.keyboard.input.voice.sha256
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.rime.backup.BackupProtection
import ing.fuyaoskyrocket.keyboard.rime.backup.RimeSyncArchive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.UUID

private const val DIRECTORY = "fuyao-v1.index"
private val announcement = Regex("fuyao-([0-9a-f]{32})-([1-9][0-9]{0,18})-([0-9a-f]{64})[.]head")
private const val HEADER_LIMIT = 128 * 1024

/** Immutable, authenticated data first. Only a verified head announces a complete generation.
 * SAF uses one append-only log per installation. WebDAV commits the index with a strong ETag. */
internal class LearningExchange(
    private val work: File,
    private val config: TransferConfig,
    private val previous: TransferReport,
    private val dav: SyncDav?,
    private val origin: String,
    private val deferNative: Boolean = false,
    private val allowed: () -> Boolean
) {
    private val folder = if (config.tree.isEmpty()) null else SyncFolder(Uri.parse(config.tree))
    private var etag: String? = null
    private val languages = if (deferNative) emptySet() else config.languages
    private val dictionaries = BackupPart.Dictionaries in config.parts
    private val models = BackupPart.PersonalModels in config.parts
    private var received = 0L

    private fun temp() = File.createTempFile("object-", ".tmp", work)
    private fun staging() = Files.createTempDirectory(work.toPath(), "snapshot-").toFile()
    private fun cipher() = BackupProtection(false, false, true, config.passphrase.toCharArray())

    private suspend fun checkActive() {
        currentCoroutineContext().ensureActive()
        check(allowed())
    }

    private fun protect(bytes: ByteArray, purpose: String): File {
        require(bytes.size in 1..BackupProtection.MAX_LEARNING)
        return try {
            val file = temp()
            cipher().use { protection ->
                file.outputStream().buffered().use { protection.encrypt(bytes.inputStream(), bytes.size, it, purpose) }
            }
            file
        } finally { bytes.fill(0) }
    }

    private fun <T> open(file: File, purpose: String, limit: Int, decode: (ByteArray) -> T): T {
        val sink = object : ByteArrayOutputStream() { fun wipe() = buf.fill(0) }
        try {
            cipher().use { it.decrypt(file, sink, purpose, limit) }
            val bytes = sink.toByteArray()
            return try { decode(bytes) } finally { bytes.fill(0) }
        } finally { sink.wipe() }
    }

    private suspend fun fetch(id: String, limit: Long): File {
        checkActive()
        val name = "fuyao-$id.bin"
        val file = temp()
        if (folder != null) folder.read(name, file, limit) else checkNotNull(dav!!.read(name, file, limit))
        received += file.length()
        require(received <= 512L shl 20 && file.digest() == id)
        return file
    }

    private suspend fun publish(file: File): String {
        checkActive()
        val hash = file.digest()
        val name = "fuyao-$hash.bin"
        if (folder != null) folder.write(name, file)
        else {
            dav!!.write(name, file)
            val verify = temp()
            checkNotNull(dav.read(name, verify, file.length()))
            check(hash == verify.digest())
            verify.delete()
        }
        return hash
    }

    private suspend fun index(): SyncIndex {
        val index = if (folder == null) {
            val file = temp()
            etag = dav!!.read(DIRECTORY, file, HEADER_LIMIT.toLong())
            if (etag == null) SyncIndex(emptyList()) else {
                require(!etag.isNullOrBlank())
                open(file, DIRECTORY, HEADER_LIMIT) { Json.decodeFromString<SyncIndex>(it.decodeToString()) }
            }
        } else {
            val latest = folder.names().mapNotNull { announcement.matchEntire(it) }.groupBy { it.groupValues[1] }
            require(latest.size <= 64)
            SyncIndex(latest.map { (id, entries) ->
                checkActive()
                val generation = entries.maxOf { it.groupValues[2].toLong() }
                val selected = entries.single { it.groupValues[2].toLong() == generation }
                val file = temp()
                folder.read(selected.value, file, HEADER_LIMIT.toLong())
                require(file.digest() == selected.groupValues[3])
                open(file, "$DIRECTORY/$id/$generation", HEADER_LIMIT) {
                    Json.decodeFromString<SyncHead>(it.decodeToString())
                }.also { require(it.source == id && it.generation == generation) }
            })
        }
        index.validate(previous)
        return index
    }

    private suspend fun announce(index: SyncIndex, own: SyncHead) {
        checkActive()
        index.validate(previous)
        if (folder == null) {
            val file = protect(Json.encodeToString(index).encodeToByteArray(), DIRECTORY)
            require(file.length() <= HEADER_LIMIT)
            dav!!.write(DIRECTORY, file, etag)
            val copy = temp()
            checkNotNull(dav.read(DIRECTORY, copy, HEADER_LIMIT.toLong()))
            if (copy.digest() != file.digest()) throw SyncConflict()
        } else {
            val file = protect(Json.encodeToString(own).encodeToByteArray(),
                "$DIRECTORY/${own.source}/${own.generation}")
            folder.write("fuyao-${own.source}-${own.generation}-${file.digest()}.head", file)
        }
    }

    private suspend fun download(head: SyncHead): PersonalBackup {
        var data: PersonalBackup? = null
        for (id in head.files) {
            val file = fetch(id, BackupProtection.MAX_PACKET_ATTACHMENT.toLong())
            val next = cipher().use { readPacket(file,it,"learning/${head.source}") }
            require(next.format in 2..3)
            data = data?.appendBatch(next) ?: next
        }
        val result = checkNotNull(data)
        require(result.ledger.receipts.size == head.count && result.fingerprint() == head.content)
        return result.upgradeUses().forSync(languages, models)
    }

    suspend fun sync(
        mergeLearning: (PersonalBackup, String) -> Unit,
        snapshot: suspend () -> PersonalBackup
    ): TransferReport {
        checkActive()
        val catalog = index()
        val old = catalog.heads.singleOrNull { it.source == config.source }
        val names = folder?.names()
        suspend fun present(id: String): Boolean {
            checkActive()
            val key = "fuyao-$id.bin"
            return if (names != null) key in names else dav!!.exists(key)
        }
        val intact = old?.takeIf { languages.isNotEmpty() && it.files.isNotEmpty() && it.files.all { id -> present(id) } }
        val peers = catalog.heads.filter { it.source != config.source }
        require(peers.size < 64)
        val blocked = peers.filter { it.source in config.blocked }.mapTo(hashSetOf()) { it.origin }
        val files = mutableListOf<File>()
        var update: PersonalBackup? = null
        for (head in peers) {
            if (head.origin in blocked) continue
            if (languages.isNotEmpty() && head.files.isNotEmpty() && previous.receipts[head.source] != head.files.last()) {
                val next = download(head).withoutSources(blocked)
                update = update?.let { combineSources(it, next) } ?: next
            }
            if (dictionaries && head.dictionary.isNotEmpty() &&
                previous.dictionaries[head.source] != head.dictionary) {
                val archive = fetch(head.dictionary, BackupProtection.MAX_ARCHIVE)
                files += cipher().use { it.read(archive, staging()).first }
                require(files.size <= 4096 && files.sumOf { it.length() } <= BackupProtection.MAX_ARCHIVE)
            }
        }
        checkActive()
        // Validate every peer before entering a local commit. No network operation holds the Rime workspace.
        val context = currentCoroutineContext()
        val merge = update?.let { next ->
            { id: String ->
                context.ensureActive()
                check(allowed())
                mergeLearning(next, id)
            }
        }
        var dictionary = ""
        var dictionaryHash = ""
        if (dictionaries) {
            val name = RimeRepository.deviceName()
            val output = staging().resolve(name.also { require(RimeSyncArchive.validDeviceName(it)) })
            check(output.mkdir())
            RimeRepository.withDeviceSnapshot(name, files, merge, idleOnly = true) { dir ->
                for (file in RimeSyncArchive.localSnapshots(RimeRepository.rimeDir, dir)) {
                    RimeSyncArchive.validateLocalSnapshot(file)
                    file.copyTo(output.resolve(file.name))
                }
            }
            val copies = output.listFiles().orEmpty().sortedBy { it.name }
            if (copies.isNotEmpty()) {
                dictionaryHash = copies.map { it.name + "/" + it.digest() }.joinToString("\n").encodeToByteArray().sha256()
                dictionary = if (old?.dictionaryHash == dictionaryHash && present(old.dictionary)) old.dictionary else {
                    val target = temp().also { check(it.delete()) }
                    cipher().use { it.write(output, target, staging(), null) }
                    publish(target)
                }
            }
        }
        if (files.isEmpty()) merge?.invoke(UUID.randomUUID().toString())
        checkActive()
        val head = if (languages.isNotEmpty()) {
            // Excluding a device must also stop forwarding data previously merged from it.
            val data = snapshot().forSync(languages, models).withoutSources(blocked)
            val fingerprint = data.fingerprint()
            val ids = if (intact?.content == fingerprint) intact.files else {
                val delta = data.appendSince(intact)
                val packet = temp()
                cipher().use { (delta ?: data).protectTo(packet,it,"learning/${config.source}") }
                val prior = if (delta != null) checkNotNull(intact).files else emptyList()
                prior + publish(packet)
            }
            SyncHead(config.source, config.label, old?.generation ?: 0L, ids,
                data.ledger.receipts.size, fingerprint, dictionary, dictionaryHash, origin)
        } else if (dictionary.isEmpty()) {
            // A device with no local snapshots has no new generation to advertise.
            old
        } else {
            val saved = old?.takeIf { deferNative }
            SyncHead(config.source, config.label, old?.generation ?: 0L, saved?.files.orEmpty(),
                saved?.count ?: 0, saved?.content.orEmpty(), dictionary, dictionaryHash, old?.origin ?: origin)
        }
        val changed = old != head
        val current = if (changed && head != null) head.copy(generation = head.generation + 1) else head
        val all = SyncIndex(peers + listOfNotNull(current))
        if (changed) announce(all, checkNotNull(current))
        val accepted = all.heads.filterNot { it.origin in blocked }
        return previous.copy(lastSuccess = System.currentTimeMillis(), changed = changed || update != null || files.isNotEmpty(),
            peers = peers.associate { it.source to it.label }, revisions = all.heads.associate { it.source to it.generation },
            receipts = if (languages.isEmpty()) emptyMap() else accepted.filter { it.files.isNotEmpty() }
                .associate { it.source to it.files.last() },
            dictionaries = if (dictionaries) accepted.associate { it.source to it.dictionary } else emptyMap())
    }
}
