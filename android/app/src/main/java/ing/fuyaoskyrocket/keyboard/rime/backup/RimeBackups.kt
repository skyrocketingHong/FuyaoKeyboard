/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.backup

import android.content.ClipData
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import ing.fuyaoskyrocket.keyboard.lm.HistoryImports
import ing.fuyaoskyrocket.keyboard.lm.LocalLearning
import ing.fuyaoskyrocket.keyboard.lm.readPacket
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.utils.appContext
import ing.fuyaoskyrocket.keyboard.utils.queryFileName
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit

internal class BackupAfterMergeException(cause: Exception) : IOException(cause)

object RimeBackups {
    private val shareRoot get() = File(appContext.cacheDir, "rime-shares")
    internal val workspace get() = File(appContext.noBackupFilesDir, "rime-restore")

    suspend fun deviceName(): String = RimeRepository.deviceName()

    suspend fun rename(name: String) = RimeRepository.withDeviceSnapshot(name) { Unit }

    internal suspend fun export(deviceName: String, protection: BackupProtection): File =
        RimeRepository.withDeviceSnapshot(deviceName) { writeShare(it, protection) }

    internal suspend fun restoreAndExport(uri: Uri, deviceName: String, protection: BackupProtection): File = withContext(Dispatchers.IO) {
        val resolver = appContext.contentResolver
        val name = when (uri.scheme) {
            ContentResolver.SCHEME_CONTENT -> resolver.queryFileName(uri) ?: uri.lastPathSegment
            ContentResolver.SCHEME_FILE -> {
                val source = File(requireNotNull(uri.path)).canonicalFile
                val external = Environment.getExternalStorageDirectory().canonicalFile.toPath()
                require(source.toPath().startsWith(external) && !source.toPath().startsWith(external.resolve("Android")))
                source.name
            }
            else -> throw IOException("Unsupported backup URI")
        }
        require(name?.endsWith(".${RimeSyncArchive.EXTENSION}", ignoreCase = true) == true)
        val staging = Files.createTempDirectory(appContext.cacheDir.toPath(), "rime-restore-").toFile()
        try {
            val archive = staging.resolve("incoming.zip")
            val stream = resolver.openInputStream(uri) ?: throw IOException("Cannot open the selected backup")
            stream.buffered().use { input ->
                archive.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        written += count
                        if (written > BackupProtection.MAX_ARCHIVE) throw IOException("Backup exceeds the size limit")
                        output.write(buffer, 0, count)
                    }
                }
            }
            val (snapshots, personal) = protection.readArchive(archive, staging, skipLegacy = !protection.learning) {
                readPacket(it,protection,BackupProtection.LEARNING)
            }
            if (protection.learning) require(personal != null)
            if (personal != null) HistoryImports.migrate()
            val merge: ((String) -> Unit)? = personal?.let { data ->
                { id -> LocalLearning.merge(data, id) }
            }
            ensureActive()
            RimeRepository.withDeviceSnapshot(deviceName, snapshots, merge) { writeShare(it, protection) }
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun writeShare(deviceDirectory: File, protection: BackupProtection): File {
        Files.createDirectories(shareRoot.toPath())
        val expiry = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        shareRoot.listFiles()?.filter { it.isFile && it.lastModified() < expiry }?.forEach { it.delete() }
        val archive = shareRoot.resolve("FuyaoKeyboard-${System.currentTimeMillis()}.${RimeSyncArchive.EXTENSION}")
        val staging = Files.createTempDirectory(appContext.cacheDir.toPath(), "rime-export-").toFile()
        try {
            // Even after restoring an older mixed archive, send back only the Rime snapshot.
            protection.writeArchive(deviceDirectory, archive, staging, null, RimeRepository.rimeDir)
            return archive
        } finally {
            staging.deleteRecursively()
        }
    }

    fun shareIntent(file: File): Intent {
        require(file.isFile && file.canonicalFile.parentFile == shareRoot.canonicalFile)
        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.rime.backups", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(appContext.contentResolver, file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, null)
    }
}
