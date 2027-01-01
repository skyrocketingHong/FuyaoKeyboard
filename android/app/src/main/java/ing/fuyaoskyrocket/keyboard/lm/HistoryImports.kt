// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.content.ContentResolver
import android.net.Uri
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.input.voice.publish
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.rime.backup.BackupProtection
import ing.fuyaoskyrocket.keyboard.rime.backup.RimeSyncArchive
import ing.fuyaoskyrocket.keyboard.utils.queryFileName
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A manual import never enables scheduled sync or writes user databases, personal terms or training rows. */
internal object HistoryImports {
    private const val PURPOSE = "native-rime-history-v1"
    private val app get() = KeyboardApplication.getInstance()
    private val prefs get() = AppPrefs.getInstance().keyboard
    private val file get() = File(app.noBackupFilesDir, "zh-Hans/$PURPOSE.bin")
    private val staging get() = File(app.cacheDir, "native-history-import")
    private val lock = Mutex()
    // Publish the rows and count together. Updating a frequency replaces the snapshot even at equal size.
    class Snapshot(val history: ImportedHistory? = null, val failed: Boolean = false)
    private val current = MutableStateFlow(Snapshot())
    val snapshot = current.asStateFlow()
    @Volatile var revision = 0L
        private set

    private fun publishChange(data: ImportedHistory?) {
        current.value = Snapshot(data)
        revision++
        PersonalTraining.nativeChanged()
        PersonalTraining.schedule()
    }

    suspend fun restored() = lock.withLock { publishChange(null) }

    suspend fun trainingHistory(): ImportedHistory = withContext(Dispatchers.IO) {
        lock.withLock {
            check(allowed && ModelPolicy.training())
            val history = load()
            if (history !== current.value.history) current.value = Snapshot(history)
            history
        }
    }
    private val allowed get() = !app.isDirectBootMode && !ModelPolicy.restoring

    val candidates: ImportedHistory?
        get() = current.value.history?.takeIf { it.size > 0 && allowed && prefs.useImported.getValue() }

    fun prepare() {
        val state = current.value
        if (state.history == null && !state.failed && allowed && prefs.useImported.getValue()) {
            app.coroutineScope.launch { inspect() }
        }
    }

    suspend fun inspect() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!allowed || current.value.history != null) return@withLock
            try {
                // Remove any private staging files left by a killed import.
                staging.deleteRecursively()
                val data = load()
                if (data.size > 0) LocalLearning.prepareHistoryFilter()
                if (allowed) current.value = Snapshot(data)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                current.value = Snapshot(failed = true)
            }
        }
    }

    fun archiveSize(): Long = if (Files.notExists(file.toPath(), NOFOLLOW_LINKS)) 0L else {
        require(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
        file.length().also { require(it in 32L..ImportedHistory.MAX_BYTES + 28L) }
    }

    suspend fun export(): ByteArray? = lock.withLock {
        check(allowed)
        load().takeIf { it.size > 0 }?.encode()
    }

    /** Never wait for an import that holds this lock while reading a Rime snapshot. */
    fun stageRestore(bytes: ByteArray, staging: File): File {
        check(ModelPolicy.restoring && lock.tryLock())
        try {
            val merged = load().merge(ImportedHistory.decode(bytes)).encode()
            try {
                require(merged.size <= ImportedHistory.MAX_BYTES)
                staging.writeBytes(TermCipher.sealBytes(PURPOSE, merged))
            } finally { merged.fill(0) }
            return file
        } finally { lock.unlock() }
    }

    private fun load(): ImportedHistory {
        current.value.history?.let { return it }
        val source = file
        if (Files.notExists(source.toPath(), NOFOLLOW_LINKS)) return ImportedHistory.empty
        require(Files.isRegularFile(source.toPath(), NOFOLLOW_LINKS) && source.length() in 32L..ImportedHistory.MAX_BYTES + 28L)
        val bytes = TermCipher.openBytes(PURPOSE, source.readBytes())
        return try { ImportedHistory.decode(bytes) } finally { bytes.fill(0) }
    }

    private fun save(data: ImportedHistory, checkActive: () -> Unit) {
        val destination = file
        val folder = checkNotNull(destination.parentFile)
        check(folder.isDirectory || folder.mkdirs())
        val stage = File.createTempFile("rime-history-", ".tmp", folder)
        try {
            val bytes = data.encode()
            val encrypted = try { TermCipher.sealBytes(PURPOSE, bytes) } finally { bytes.fill(0) }
            stage.outputStream().use { it.write(encrypted); it.fd.sync() }
            checkActive()
            stage.publish(destination)
        } finally {
            stage.delete()
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        lock.withLock {
            check(allowed)
            check(staging.deleteRecursively())
            Files.deleteIfExists(file.toPath())
            publishChange(ImportedHistory.empty)
        }
    }

    suspend fun importFrom(uri: Uri?): ImportedHistory.Receipt = withContext(Dispatchers.IO) {
        val scope = this
        fun checkAccess() {
            scope.ensureActive()
            check(allowed)
        }
        lock.withLock {
            checkAccess()
            val existing = load()
            val (merged, receipt) = if (uri == null) RimeRepository.withLocalHistory { dir ->
                existing.merge(RimeSyncArchive.localSnapshots(RimeRepository.rimeDir, dir), ::checkAccess)
            } else readDocument(uri, existing, ::checkAccess)
            if ((current.value.history?.size ?: 0) == 0) LocalLearning.prepareHistoryFilter()
            checkAccess()
            if (merged !== existing) {
                save(merged, ::checkAccess)
                publishChange(merged)
            } else if (merged !== current.value.history) current.value = Snapshot(merged)
            receipt
        }
    }

    private fun readDocument(uri: Uri, existing: ImportedHistory, checkAccess: () -> Unit):
        Pair<ImportedHistory, ImportedHistory.Receipt> {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        val resolver = app.contentResolver
        val name = checkNotNull(resolver.queryFileName(uri))
        require(RimeSyncArchive.validDeviceName(name))
        val plain = name.endsWith(".userdb.txt")
        require(plain || name.endsWith(".${RimeSyncArchive.EXTENSION}", true) || name.endsWith(".zip", true))
        val dir = staging
        check(dir.deleteRecursively() && dir.mkdir())
        try {
            val source = dir.resolve(if (plain) name else "incoming.zip")
            checkNotNull(resolver.openInputStream(uri)).use {
                it.copyBounded(source, if (plain) 32 shl 20 else BackupProtection.MAX_ARCHIVE.toInt())
            }
            checkAccess()
            val snapshots = if (plain) listOf(source) else RimeSyncArchive.extract(source,
                Files.createDirectory(dir.resolve("snapshots").toPath()).toFile())
            return existing.merge(snapshots, checkAccess)
        } finally {
            dir.deleteRecursively()
        }
    }
}
