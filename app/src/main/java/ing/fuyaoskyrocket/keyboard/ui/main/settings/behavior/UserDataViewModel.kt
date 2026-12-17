/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.RecentlyUsed
import ing.fuyaoskyrocket.keyboard.data.TransferProgress
import ing.fuyaoskyrocket.keyboard.data.TransferProgress.Stage
import ing.fuyaoskyrocket.keyboard.data.UserDataManager
import ing.fuyaoskyrocket.keyboard.data.UserDataPart
import ing.fuyaoskyrocket.keyboard.data.clipboard.ClipboardManager
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
import ing.fuyaoskyrocket.keyboard.utils.Const
import ing.fuyaoskyrocket.keyboard.utils.formatDateTime
import ing.fuyaoskyrocket.keyboard.utils.toast
import ing.fuyaoskyrocket.keyboard.utils.versionCodeCompat
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal sealed interface TransferState {
    data class Running(val progress: TransferProgress) : TransferState
    data class Review(
        val preview: UserDataManager.Preview,
        val selected: Set<UserDataPart> = preview.available,
        val decision: CompletableDeferred<Set<UserDataPart>> = CompletableDeferred()
    ) : TransferState
    data class Imported(val timestamp: Long) : TransferState
    data class Result(val progress: TransferProgress, val error: Int? = null) : TransferState
}

internal class UserDataViewModel : ViewModel() {
    private val app = KeyboardApplication.getInstance()
    private val resolver = app.contentResolver
    val state = MutableStateFlow<TransferState?>(null)
    private val manager = UserDataManager(::directory, ::report)
    var exportTimestamp = System.currentTimeMillis()

    private fun directory(part: UserDataPart): File = when (part) {
        UserDataPart.Settings, UserDataPart.Databases -> app.dataDir.resolve(part.folder)
        UserDataPart.External -> checkNotNull(app.getExternalFilesDir(null))
        UserDataPart.Recent -> app.filesDir.resolve(RecentlyUsed.DIR_NAME)
    }

    private fun report(progress: TransferProgress) {
        state.value = TransferState.Running(progress)
    }

    fun toggle(part: UserDataPart) {
        val review = state.value as? TransferState.Review ?: return
        if (review.decision.isCompleted || part !in review.preview.available) return
        val selected = review.selected
        state.compareAndSet(review, review.copy(selected = if (part in selected) selected - part else selected + part))
    }

    fun confirm() {
        val review = state.value as? TransferState.Review ?: return
        if (review.selected.isNotEmpty()) review.decision.complete(review.selected)
    }

    fun dismiss() {
        when (val current = state.value) {
            is TransferState.Review -> current.decision.complete(emptySet())
            is TransferState.Result -> state.compareAndSet(current, null)
            else -> Unit
        }
    }

    fun export(uri: Uri) = start(Stage.Sync) { workspace ->
        val archive = workspace.resolve("backup.zip")
        RimeRepository.withUserDataSnapshot {
            val info = app.packageManager.getPackageInfo(app.packageName, 0)
            ClipboardManager.withStableHistory {
                manager.export(archive, UserDataManager.Metadata(
                    info.packageName, info.versionCodeCompat, Const.versionName, exportTimestamp
                ))
            }
        }
        // Slow document providers must not hold the keyboard's workspace lock.
        val size = archive.length()
        report(TransferProgress(Stage.Save, total = size))
        checkNotNull(resolver.openOutputStream(uri, "wt")).use { output ->
            archive.inputStream().use { input -> manager.transfer(input, output, Stage.Save, size) }
        }
        state.value = TransferState.Result(TransferProgress(Stage.Save, size, size))
    }

    fun inspect(uri: Uri) = start(Stage.Read) { workspace ->
        val archive = workspace.resolve("backup.zip")
        val size = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L
            }
        }.getOrNull() ?: 0L
        checkNotNull(resolver.openInputStream(uri)).use { input ->
            archive.outputStream().use { output -> manager.transfer(input, output, Stage.Read, size) }
        }
        val preview = manager.inspect(archive, workspace, app.packageName)
        archive.delete()
        // Keep the verified files private and stable across rotation and until the user decides.
        val review = TransferState.Review(preview)
        state.value = review
        val selected = review.decision.await()
        if (selected.isEmpty()) {
            state.value = null
            return@start
        }
        report(TransferProgress(Stage.Stop))
        RimeRepository.importUserData {
            ClipboardManager.withStableHistory { manager.restore(workspace, preview, selected) }
            state.value = TransferState.Imported(preview.metadata.exportTime)
            // Once preferences or databases have changed, rotation must not cancel the restart.
            app.coroutineScope.launch {
                try {
                    AppUtil.showRestartNotification(app)
                    app.toast(app.getString(R.string.user_data_imported, formatDateTime(preview.metadata.exportTime)))
                    delay(400L)
                } finally {
                    AppUtil.exit()
                }
            }
        }
    }

    private fun start(stage: Stage, action: suspend (File) -> Unit) {
        if (!state.compareAndSet(null, TransferState.Running(TransferProgress(stage)))) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val workspace = Files.createTempDirectory(app.cacheDir.toPath(), "user-data-").toFile()
                try {
                    action(workspace)
                } finally {
                    workspace.deleteRecursively()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val progress = (state.value as? TransferState.Running)?.progress ?: TransferProgress(stage)
                val message = when {
                    error is UserDataManager.WrongPackage -> R.string.exception_user_data_package_name_mismatch
                    error is UserDataManager.RollbackFailed -> R.string.transfer_rollback_failed
                    progress.stage == Stage.Check -> R.string.transfer_invalid
                    progress.stage == Stage.Restore -> R.string.transfer_restore_failed
                    progress.stage == Stage.Sync || progress.stage == Stage.Stop -> R.string.transfer_engine_failed
                    else -> R.string.transfer_io_failed
                }
                state.value = TransferState.Result(progress, message)
            }
        }
    }
}
