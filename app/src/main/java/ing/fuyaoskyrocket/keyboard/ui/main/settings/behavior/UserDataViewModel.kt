/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.net.Uri
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeFilesManager
import ing.fuyaoskyrocket.keyboard.data.BackupPart
import ing.fuyaoskyrocket.keyboard.data.BackupManifest
import ing.fuyaoskyrocket.keyboard.data.KeyboardBackup
import ing.fuyaoskyrocket.keyboard.data.PortableArchive
import ing.fuyaoskyrocket.keyboard.rime.backup.BackupProtection
import ing.fuyaoskyrocket.keyboard.rime.backup.BackupPasswordException
import ing.fuyaoskyrocket.keyboard.input.voice.digest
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
import ing.fuyaoskyrocket.keyboard.utils.formatDateTime
import ing.fuyaoskyrocket.keyboard.utils.toast
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal sealed interface TransferState {
    data class Options(val selected: Set<BackupPart>) : TransferState
    data class Unlock(val decision: CompletableDeferred<CharArray?> = CompletableDeferred()) : TransferState
    data class Inventory(
        val manifest: BackupManifest, val blocked: Set<BackupPart> = emptySet(),
        val selected: Set<BackupPart> = manifest.sizes.keys - blocked,
        val decision: CompletableDeferred<Set<BackupPart>> = CompletableDeferred()
    ) : TransferState
    data class Save(val manifest: BackupManifest, val destination: CompletableDeferred<Uri?> = CompletableDeferred()) : TransferState
    data class Running(val progress: TransferProgress) : TransferState
    data class Review(
        val preview: UserDataManager.Preview,
        val selected: Set<UserDataPart> = preview.available,
        val decision: CompletableDeferred<Set<UserDataPart>> = CompletableDeferred()
    ) : TransferState
    data class Imported(val timestamp: Long) : TransferState
    data class Result(val progress: TransferProgress, val error: Int? = null, val manifest: BackupManifest? = null) : TransferState
}

internal class UserDataViewModel : ViewModel() {
    private val app = KeyboardApplication.getInstance()
    private val resolver = app.contentResolver
    val state = MutableStateFlow<TransferState?>(null)
    private val manager = UserDataManager(::directory, ::report)
    val password = TextFieldState()
    val repeat = TextFieldState()
    val valid get() = password.text.length in 12..256 && password.text.isNotBlank()
    var firstInstall = false

    fun options(parts: Set<BackupPart>) {
        state.compareAndSet(null, TransferState.Options(parts))
    }

    fun toggle(part: BackupPart) {
        when (val current = state.value) {
            is TransferState.Options -> state.compareAndSet(current, current.copy(selected =
                if (part in current.selected) current.selected - part else current.selected + part))
            is TransferState.Inventory -> if (part !in current.blocked && part in current.manifest.sizes)
                state.compareAndSet(current, current.copy(selected =
                    if (part in current.selected) current.selected - part else current.selected + part))
            else -> Unit
        }
    }

    private fun clear() {
        password.setTextAndPlaceCursorAtEnd("")
        repeat.setTextAndPlaceCursorAtEnd("")
    }

    private fun takePassword(): CharArray {
        val result = password.text.let { text -> CharArray(text.length) { text[it] } }
        clear()
        return result
    }

    fun unlock() {
        val current = state.value as? TransferState.Unlock ?: return
        if (valid) current.decision.complete(takePassword())
    }

    override fun onCleared() { clear() }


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
        val current = state.value
        if (current is TransferState.Inventory && current.selected.isNotEmpty()) {
            current.decision.complete(current.selected)
            return
        }
        val review = current as? TransferState.Review ?: return
        if (review.selected.isNotEmpty()) review.decision.complete(review.selected)
    }

    fun dismiss() {
        clear()
        when (val current = state.value) {
            is TransferState.Options -> state.compareAndSet(current, null)
            is TransferState.Unlock -> current.decision.complete(null)
            is TransferState.Inventory -> current.decision.complete(emptySet())
            is TransferState.Save -> current.destination.complete(null)
            is TransferState.Review -> current.decision.complete(emptySet())
            is TransferState.Result -> state.compareAndSet(current, null)
            else -> Unit
        }
    }

    fun export() {
        val options = state.value as? TransferState.Options ?: return
        if (!valid || !password.text.contentEquals(repeat.text) || options.selected.isEmpty()) return
        val chars = takePassword()
        start(Stage.Sync, options) { workspace ->
            val archive = workspace.resolve("backup.fkb")
            val manifest = BackupProtection(false, false, true, chars).use {
                KeyboardBackup(workspace, it, ::report).export(archive, options.selected)
            }
            if (manifest.sizes.isEmpty()) {
                state.value = TransferState.Result(TransferProgress(Stage.Scan), R.string.portable_empty, manifest)
                return@start
            }
            val save = TransferState.Save(manifest)
            state.value = save
            val uri = save.destination.await()
            if (uri == null) {
                state.value = null
                return@start
            }
            val size = archive.length()
            report(TransferProgress(Stage.Save, total = size))
            checkNotNull(resolver.openOutputStream(uri, "wt")).use { output ->
                archive.inputStream().use { input -> manager.transfer(input, output, Stage.Save, size) }
            }
            val hash = java.security.MessageDigest.getInstance("SHA-256")
            checkNotNull(resolver.openInputStream(uri)).use { input ->
                val bytes = ByteArray(128 * 1024)
                var count = 0L
                while (true) {
                    val length = input.read(bytes)
                    if (length < 0) break
                    count += length
                    check(count <= size)
                    hash.update(bytes, 0, length)
                }
                check(count == size && hash.digest().toHexString() == archive.digest())
            }
            state.value = TransferState.Result(TransferProgress(Stage.Save, size, size), manifest = manifest)
        }
    }

    private suspend fun importPortable(archive: File, workspace: File) {
        val unlock = TransferState.Unlock()
        state.value = unlock
        val chars = unlock.decision.await()
        if (chars == null) {
            state.value = null
            return
        }
        BackupProtection(false, false, true, chars).use { protection ->
            report(TransferProgress(Stage.Check))
            val inventory = PortableArchive(::report).inspect(archive, workspace, protection)
            archive.delete()
            val manifest = inventory.manifest
            val backup = KeyboardBackup(workspace, protection, ::report)
            val review = TransferState.Inventory(manifest, backup.incompatible(inventory))
            state.value = review
            val selected = review.decision.await()
            if (selected.isEmpty()) {
                state.value = null
                return
            }
            check(!firstInstall || BackupPart.Schemas in selected && inventory.hasSchema())
            inventory.extract(selected, ::report)
            report(TransferProgress(Stage.Stop))
            RimeRepository.importUserData {
                val complete = backup.restore(selected)
                restart(manifest.timestamp, complete)
            }
        }
    }

    private fun restart(timestamp: Long, complete: Boolean = true) {
        state.value = TransferState.Imported(timestamp)
        app.coroutineScope.launch {
            try {
                AppUtil.showRestartNotification(app)
                app.toast(if (complete) app.getString(R.string.user_data_imported, formatDateTime(timestamp))
                    else app.getString(R.string.portable_retrain))
                delay(600L)
            } finally {
                AppUtil.exit()
            }
        }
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
        if (PortableArchive.encrypted(archive)) {
            importPortable(archive, workspace)
            return@start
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
            val restored = if (UserDataPart.External in selected && preview.metadata.packageName != app.packageName) {
                val external = directory(UserDataPart.External)
                val staged = workspace.resolve(UserDataPart.External.folder)
                preview.copy(items = preview.items.map { item ->
                    if (item.part == UserDataPart.External && item.path.startsWith("theme/") &&
                        item.path.endsWith(".json")) {
                        val file = staged.resolve(item.path)
                        ThemeFilesManager.rebase(file, external.resolve("theme"))
                        item.copy(size = file.length())
                    } else item
                })
            } else preview
            ClipboardManager.withStableHistory {
                if (UserDataPart.Databases in selected) ClipboardManager.replaceHistory {
                    manager.restore(workspace, restored, selected)
                } else manager.restore(workspace, restored, selected)
            }
            restart(preview.metadata.exportTime)
        }
    }

    private fun start(stage: Stage, expected: TransferState? = null, action: suspend (File) -> Unit) {
        if (!state.compareAndSet(expected, TransferState.Running(TransferProgress(stage)))) return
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
                    error is BackupPasswordException -> R.string.backup_failed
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
