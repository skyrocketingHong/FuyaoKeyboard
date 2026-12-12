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
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.utils.appContext
import ing.fuyaoskyrocket.keyboard.utils.queryFileName
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit

internal class BackupAfterMergeException(cause: Exception) : IOException(cause)

object RimeBackups {
    private const val MAX_ARCHIVE_BYTES = 256L shl 20
    private val shareRoot get() = File(appContext.cacheDir, "rime-shares")
    internal val workspace get() = File(appContext.noBackupFilesDir, "rime-restore")

    suspend fun deviceName(): String = RimeRepository.deviceName()

    suspend fun rename(name: String) = RimeRepository.withDeviceSnapshot(name) { Unit }

    suspend fun export(deviceName: String): File =
        RimeRepository.withDeviceSnapshot(deviceName, afterSync = ::writeShare)

    suspend fun restoreAndExport(uri: Uri, deviceName: String): File = withContext(Dispatchers.IO) {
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
                        if (written > MAX_ARCHIVE_BYTES) throw IOException("Backup exceeds the size limit")
                        output.write(buffer, 0, count)
                    }
                }
            }
            val dictionaries = Files.createDirectory(staging.resolve("snapshots").toPath()).toFile()
            val snapshots = RimeSyncArchive.extract(archive, dictionaries)
            ensureActive()
            RimeRepository.withDeviceSnapshot(deviceName, snapshots, ::writeShare)
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun writeShare(deviceDirectory: File): File {
        Files.createDirectories(shareRoot.toPath())
        val expiry = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        shareRoot.listFiles()?.filter { it.isFile && it.lastModified() < expiry }?.forEach { it.delete() }
        val archive = shareRoot.resolve("FuyaoKeyboard-${System.currentTimeMillis()}.${RimeSyncArchive.EXTENSION}")
        RimeSyncArchive.write(deviceDirectory, archive)
        return archive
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
