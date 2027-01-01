// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.content.ContentResolver
import android.net.Uri
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.data.BackupTransfer
import ing.fuyaoskyrocket.keyboard.input.voice.sha256
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.rime.awaitTrainingSlot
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Import is a one-shot write to the native dictionary. Only older installations have a v1 file. */
internal object HistoryImports {
    private const val LEGACY = "native-rime-history-v1"
    private val app get() = KeyboardApplication.getInstance()
    private val file get() = File(app.noBackupFilesDir, "zh-Hans/$LEGACY.bin")
    private val staging get() = File(app.cacheDir, "native-history-import")
    private val lock = Mutex()
    private val migrating = MutableStateFlow<ImportProgress?>(null)
    val migration = migrating.asStateFlow()
    private val failed = MutableStateFlow(false)
    val migrationFailed = failed.asStateFlow()

    /** A marker committed with the terms makes a crash between COMMIT and unlink safe to retry. */
    suspend fun migrate(): Unit = withContext(Dispatchers.IO) {
        lock.withLock {
            check(!app.isDirectBootMode)
            val source = file
            if (Files.notExists(source.toPath(), NOFOLLOW_LINKS)) {
                failed.value = false
                return@withLock
            }
            check(!ModelPolicy.restoring)
            migrating.value = ImportProgress(ImportStage.Preparing)
            try {
                require(Files.isRegularFile(source.toPath(), NOFOLLOW_LINKS) &&
                    source.length() in 32L..ImportedHistory.MAX_BYTES + 28L)
                val sealed = source.readBytes()
                val marker = sealed.sha256()
                if (!LocalLearning.importCommitted(marker)) {
                    val plain = TermCipher.openBytes(LEGACY,sealed)
                    val batch = try {
                        ImportedHistory.decode(plain) { ensureActive(); migrating.value = it }
                    } finally { plain.fill(0) }
                    val preferences = app.getSharedPreferences(app.packageName + "_preferences", 0)
                    val enabled = preferences.getBoolean("native_history_candidates",true)
                    LocalLearning.importWords(batch,marker,enabled) { migrating.value = it }
                    check(LocalLearning.importCommitted(marker))
                }
                Files.delete(source.toPath())
                failed.value = false
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                failed.value = true
                throw error
            } finally {
                migrating.value = null
            }
        }
    }

    suspend fun importFrom(uri: Uri? = null, progress: (ImportProgress) -> Unit = {}): ImportedHistory.Receipt =
        withContext(Dispatchers.IO) {
            val scope = this
            fun report(value: ImportProgress) {
                scope.ensureActive()
                check(!app.isDirectBootMode && !ModelPolicy.restoring)
                progress(value)
            }
            report(ImportProgress(ImportStage.Preparing))
            check(BackupTransfer.gate.tryLock())
            try {
                migrate()
                val batch = if (uri == null) {
                    awaitTrainingSlot(manual = true, onWait = {}) {
                        RimeRepository.withTrainingHistory { files, _ -> ImportedHistory.read(files,::report) }
                    }
                } else readDocument(uri,::report)
                LocalLearning.importWords(batch,null,true,::report)
            } finally { BackupTransfer.gate.unlock() }
        }

    private fun readDocument(uri: Uri, progress: (ImportProgress) -> Unit): ImportedHistory {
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
            progress(ImportProgress(ImportStage.Reading))
            val snapshots = if (plain) listOf(source) else RimeSyncArchive.extract(source,
                Files.createDirectory(dir.resolve("snapshots").toPath()).toFile())
            return ImportedHistory.read(snapshots,progress)
        } finally { dir.deleteRecursively() }
    }
}
