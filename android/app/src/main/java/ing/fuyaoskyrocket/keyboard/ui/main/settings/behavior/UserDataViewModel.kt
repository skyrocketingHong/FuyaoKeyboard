/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.daemon.RimeDaemon
import ing.fuyaoskyrocket.keyboard.data.BackupCatalog
import ing.fuyaoskyrocket.keyboard.data.BackupManifest
import ing.fuyaoskyrocket.keyboard.data.BackupPart
import ing.fuyaoskyrocket.keyboard.data.BackupSourceError
import ing.fuyaoskyrocket.keyboard.data.BackupSources
import ing.fuyaoskyrocket.keyboard.data.BackupSpace
import ing.fuyaoskyrocket.keyboard.data.BackupTransfer
import ing.fuyaoskyrocket.keyboard.data.KeyboardBackup
import ing.fuyaoskyrocket.keyboard.data.PortableArchive
import ing.fuyaoskyrocket.keyboard.data.RecentlyUsed
import ing.fuyaoskyrocket.keyboard.data.RestoreReport
import ing.fuyaoskyrocket.keyboard.data.RestoreReports
import ing.fuyaoskyrocket.keyboard.data.TransferProgress
import ing.fuyaoskyrocket.keyboard.data.TransferProgress.Stage
import ing.fuyaoskyrocket.keyboard.data.UserDataManager
import ing.fuyaoskyrocket.keyboard.data.UserDataPart
import ing.fuyaoskyrocket.keyboard.data.checkSpace
import ing.fuyaoskyrocket.keyboard.data.clipboard.ClipboardManager
import ing.fuyaoskyrocket.keyboard.data.hasSchema
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeFilesManager
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.toggleGroup
import ing.fuyaoskyrocket.keyboard.input.voice.digest
import ing.fuyaoskyrocket.keyboard.lm.HistoryImports
import ing.fuyaoskyrocket.keyboard.lm.HistoryRefresh
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.rime.backup.BackupPasswordException
import ing.fuyaoskyrocket.keyboard.rime.backup.BackupProtection
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
import ing.fuyaoskyrocket.keyboard.utils.formatDateTime
import ing.fuyaoskyrocket.keyboard.utils.iso8601UTCDateTime
import ing.fuyaoskyrocket.keyboard.utils.toast
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface TransferState {
    data class ThemeChoice(val themes: List<Theme.Custom>, val index: Int) : TransferState
    data class Options(val selected: Set<BackupPart>, val filename: String) : TransferState
    data class Unlock(val failed: Boolean = false, val decision: CompletableDeferred<CharArray?> = CompletableDeferred()) : TransferState
    data class Inventory(
        val manifest: BackupManifest, val blocked: Set<BackupPart>,
        val selected: Set<BackupPart> = manifest.sizes.keys - blocked - BackupPart.KeyCalibration,
        val decision: CompletableDeferred<Set<BackupPart>> = CompletableDeferred(),
        val inputSources: Set<BackupPart>,
        val hasLocalSchemas: Boolean = false
    ) : TransferState {
        val needsSchemas get() = BackupPart.Dictionaries in selected && !hasLocalSchemas && BackupPart.Schemas !in selected
        fun canRestore(firstInstall: Boolean) = selected.isNotEmpty() && !needsSchemas &&
            (!firstInstall || selected.any { it in inputSources })
    }
    data class Save(
        val filename: String, val size: Long, val manifest: BackupManifest?,
        val written: Uri? = null, val error: Int? = null,
        val destination: CompletableDeferred<Destination?> = CompletableDeferred()
    ) : TransferState
    data class Running(val progress: TransferProgress, val cancellable: Boolean) : TransferState
    data class Review(
        val preview: UserDataManager.Preview, val selected: Set<UserDataPart> = preview.available,
        val decision: CompletableDeferred<Set<UserDataPart>> = CompletableDeferred()
    ) : TransferState
    data class Report(val summary: RestoreReport) : TransferState
    data class Imported(val timestamp: Long) : TransferState
    data class Result(
        val progress: TransferProgress, val error: Int? = null, val manifest: BackupManifest? = null,
        val saved: Uri? = null, val name: String? = null, val space: BackupSpace? = null
    ) : TransferState
}

internal data class Destination(val uri: Uri, val verifyOnly: Boolean)
private class MissingSchema(val legacy: Boolean = false) : Exception()

internal class UserDataViewModel : ViewModel() {
    private val app = KeyboardApplication.getInstance()
    private val resolver = app.contentResolver
    private val reports = RestoreReports(app.noBackupFilesDir)
    suspend fun pendingReport(): Boolean {
        if (state.value != null) return false
        val report = withContext(Dispatchers.IO) { reports.read() } ?: return false
        return state.compareAndSet(null, TransferState.Report(report))
    }
    val state = MutableStateFlow<TransferState?>(null)
    val catalog = MutableStateFlow<BackupCatalog?>(null)
    var scanFailed by mutableStateOf(false)
        private set
    val selected = MutableStateFlow<Set<BackupPart>>(emptySet())
    private val manager = UserDataManager(::directory, ::report)
    val password = TextFieldState()
    val repeat = TextFieldState()
    val valid get() = password.text.length in 12..256 && password.text.isNotBlank()
    var firstInstall = false
    private var scan: Job? = null
    private var task: Job? = null
    @Volatile private var committing = false

    fun refresh(preset: Set<BackupPart> = selected.value) {
        scan?.cancel()
        catalog.value = null
        scanFailed = false
        scan = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { BackupSources().scan() }
                selected.value = preset intersect result.available
                catalog.value = result
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Keep the original preset for a retry without enabling export.
                selected.value = preset
                scanFailed = true
            }
        }
    }

    fun options() {
        val parts = selected.value
        if (parts.isEmpty()) return
        val filename = "FuyaoKeyboard_" + iso8601UTCDateTime(System.currentTimeMillis()) + ".fkb"
        state.compareAndSet(null, TransferState.Options(parts, filename))
    }

    fun toggle(parts: Set<BackupPart>) {
        when (val current = state.value) {
            null -> selected.value = selected.value.toggleGroup(parts intersect catalog.value?.available.orEmpty())
            is TransferState.Inventory -> if (!current.decision.isCompleted) {
                val available = current.manifest.sizes.keys - current.blocked
                state.compareAndSet(current, current.copy(selected = current.selected.toggleGroup(parts intersect available)))
            }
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

    private var lastProgress = 0L
    private fun report(progress: TransferProgress) {
        if (!committing) task?.ensureActive()
        val previous = (state.value as? TransferState.Running)?.progress
        val now = android.os.SystemClock.elapsedRealtime()
        if (previous?.stage == progress.stage && previous.category == progress.category &&
            previous.part == progress.part && progress.bytes < progress.total &&
            now - lastProgress < 80L) return
        lastProgress = now
        state.value = TransferState.Running(progress, !committing)
    }

    @Synchronized private fun beginCommit() {
        task?.ensureActive()
        committing = true
        report(TransferProgress(Stage.Stop))
    }

    @Synchronized fun cancel() {
        if (!committing && state.value is TransferState.Running) task?.cancel()
    }

    fun toggle(part: UserDataPart) {
        val review = state.value as? TransferState.Review ?: return
        if (!review.decision.isCompleted && part in review.preview.available)
            state.compareAndSet(review, review.copy(selected = review.selected.toggleGroup(setOf(part))))
    }

    fun confirm() {
        when (val current = state.value) {
            is TransferState.Inventory -> if (current.canRestore(firstInstall)) current.decision.complete(current.selected)
            is TransferState.Review -> if (current.selected.isNotEmpty()) current.decision.complete(current.selected)
            else -> Unit
        }
    }

    fun dismiss() {
        clear()
        when (val current = state.value) {
            is TransferState.Report -> {
                reports.clear()
                state.compareAndSet(current, null)
                refresh(BackupPart.defaults)
            }
            is TransferState.Result -> {
                state.compareAndSet(current, null)
                if (current.error != null && !firstInstall) refresh()
            }
            is TransferState.Options, is TransferState.ThemeChoice -> state.compareAndSet(current, null)
            is TransferState.Unlock -> current.decision.complete(null)
            is TransferState.Inventory -> current.decision.complete(emptySet())
            is TransferState.Save -> current.destination.complete(null)
            is TransferState.Review -> current.decision.complete(emptySet())
            else -> Unit
        }
    }

    var includeHistory by mutableStateOf(true)

    fun export() {
        val options = state.value as? TransferState.Options ?: return
        if (!valid || !password.text.contentEquals(repeat.text) || options.selected.isEmpty()) return
        val chars = takePassword()
        val stage = if (BackupPart.Dictionaries in options.selected) Stage.Sync else Stage.Scan
        start(stage, options, chars) { workspace ->
            val archive = workspace.resolve("backup.fkb")
            val manifest = BackupProtection(false, false, true, chars).use {
                KeyboardBackup(workspace, it, ::report).export(archive, options.selected, includeHistory = includeHistory)
            }
            if (manifest.sizes.isEmpty()) {
                state.value = TransferState.Result(TransferProgress(Stage.Scan), R.string.portable_empty, manifest)
                return@start
            }
            save(archive, options.filename, manifest)
        }
    }

    fun themes() {
        val themes = ThemeManager.getAllThemes().mapNotNull {
            when (it) {
                is Theme.Custom -> it
                is Theme.Monet -> it.toCustom()
                else -> null
            }
        }
        state.compareAndSet(null, TransferState.ThemeChoice(themes, 0))
    }

    fun exportTheme(choice: TransferState.ThemeChoice) = start(Stage.Pack, choice) { workspace ->
        val theme = choice.themes[choice.index]
        val file = workspace.resolve("theme.zip")
        file.outputStream().use { ThemeFilesManager.exportTheme(theme, it).getOrThrow() }
        save(file, theme.name.substringAfterLast('/') + ".zip", null)
    }

    private suspend fun <T> waitFor(action: CompletableDeferred<T>) =
        withTimeoutOrNull(15 * 60_000L) { action.await() }

    private suspend fun save(file: File, name: String, manifest: BackupManifest?) {
        val size = file.length()
        val digest = file.digest()
        var page = TransferState.Save(name, size, manifest)
        while (true) {
            state.value = page
            val destination = waitFor(page.destination)
            if (destination == null) {
                state.value = null
                return
            }
            val uri = destination.uri
            var written = destination.verifyOnly
            try {
                if (!written) {
                    report(TransferProgress(Stage.Save, total = size))
                    checkNotNull(resolver.openOutputStream(uri, "wt")).use { output ->
                        file.inputStream().use { input -> manager.transfer(input, output, Stage.Save, size) }
                    }
                    written = true
                }
                report(TransferProgress(Stage.Verify, total = size))
                checkNotNull(resolver.openInputStream(uri)).use { input ->
                    BackupTransfer.verify(input, size, digest) { done ->
                        report(TransferProgress(Stage.Verify, done, size))
                    }
                }
                val savedName = runCatching {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                }.getOrNull() ?: name
                state.value = TransferState.Result(TransferProgress(Stage.Verify, size, size),
                    manifest = manifest, saved = uri, name = savedName)
                return
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                page = TransferState.Save(name, size, manifest, if (written) uri else null,
                    if (written) R.string.backup_verify_failed else R.string.transfer_io_failed)
            }
        }
    }

    private suspend fun importPortable(archive: File, workspace: File) {
        var failed = false
        while (true) {
            val unlock = TransferState.Unlock(failed)
            state.value = unlock
            val chars = waitFor(unlock.decision)
            if (chars == null) {
                state.value = null
                return
            }
            BackupProtection(false, false, true, chars).use { protection ->
                report(TransferProgress(Stage.Check))
                val inventory = try {
                    PortableArchive(::report).inspect(archive, workspace, protection)
                } catch (_: BackupPasswordException) {
                    failed = true
                    return@use
                }
                archive.delete()
                if (firstInstall && !inventory.hasInputSource(inventory.manifest.sizes.keys)) throw MissingSchema()
                val backup = KeyboardBackup(workspace, protection, ::report)
                val review = TransferState.Inventory(inventory.manifest, backup.incompatible(inventory),
                    inputSources = inventory.inputSources,
                    hasLocalSchemas = BackupPart.Dictionaries in inventory.manifest.sizes && RimeRepository.files.hasSchemaSource())
                state.value = review
                val parts = waitFor(review.decision).orEmpty()
                if (parts.isEmpty()) {
                    state.value = null
                    return
                }
                if (firstInstall && !inventory.hasInputSource(parts)) throw MissingSchema()
                inventory.extract(parts, ::report)
                val blocked = if (BackupPart.KeyCalibration in parts && !backup.acceptsCalibration())
                    review.blocked + BackupPart.KeyCalibration else review.blocked
                val compatible = parts - blocked
                if (compatible.isEmpty()) {
                    state.value = TransferState.Report(RestoreReport.portable(inventory.manifest, compatible, blocked,
                        complete = true, prepareSpeech = false))
                    return
                }
                // Migrate any existing local imports before taking the engine and database locks.
                if (compatible.any { it == BackupPart.PersonalMandarin || it in BackupPart.restoreOnly }) {
                    try {
                        HistoryImports.migrate()
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (failure: Exception) {
                        throw BackupSourceError(BackupPart.PersonalMandarin, failure)
                    }
                }
                beginCommit()
                RimeRepository.importUserData {
                    val complete = backup.restore(compatible)
                    val prepare = BackupPart.Npu in inventory.manifest.selected &&
                        BackupPart.Npu !in inventory.manifest.sizes &&
                        inventory.manifest.bundledNpu
                    restart(RestoreReport.portable(inventory.manifest, compatible, blocked, complete, prepare))
                }
                return
            }
        }
    }

    private fun restart(report: RestoreReport) {
        val timestamp = report.timestamp
        // A report write failure cannot undo an already committed restore.
        val saved = runCatching { reports.save(report) }.isSuccess
        state.value = TransferState.Imported(timestamp)
        app.coroutineScope.launch {
            try {
                runCatching { AppUtil.showRestartNotification(app) }
                app.toast(when {
                    !saved -> app.getString(R.string.backup_report_failed)
                    BackupPart.PersonalModels in report.attention -> app.getString(R.string.portable_retrain)
                    else -> app.getString(R.string.user_data_imported, formatDateTime(timestamp, app.resources.configuration.locales[0]))
                })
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
        workspace.checkSpace(size)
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
        if (firstInstall && !preview.hasSchema()) throw MissingSchema(legacy = true)
        val review = TransferState.Review(preview)
        state.value = review
        val selected = waitFor(review.decision) ?: emptySet()
        if (selected.isEmpty()) {
            state.value = null
            return@start
        }
        check(!firstInstall || UserDataPart.External in selected)
        beginCommit()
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
                fun publish() = manager.restore(workspace, restored, selected) {
                    if (firstInstall) RimeDaemon.deployRestoredData(emptyList())
                    if (UserDataPart.External in selected && preview.items.any {
                            it.part == UserDataPart.External && it.path.startsWith("data/rime/")
                        }) HistoryRefresh.invalidateSnapshot()
                }
                if (UserDataPart.Databases in selected) ClipboardManager.replaceHistory(::publish)
                else publish()
            }
            restart(RestoreReport(preview.metadata.exportTime, legacy = selected,
                legacySkipped = preview.sizes.keys - selected))
        }
    }

    private fun start(stage: Stage, expected: TransferState? = null, secret: CharArray? = null,
                      action: suspend (File) -> Unit) {
        val initial = TransferState.Running(TransferProgress(stage), true)
        if (!state.compareAndSet(expected, initial)) {
            secret?.fill('\u0000')
            return
        }
        if (!BackupTransfer.gate.tryLock()) {
            secret?.fill('\u0000')
            state.value = TransferState.Result(initial.progress, R.string.lm_busy)
            return
        }
        committing = false
        val running = viewModelScope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val workspace = Files.createTempDirectory(app.cacheDir.toPath(), "user-data-").toFile()
                try {
                    action(workspace)
                } finally {
                    workspace.deleteRecursively()
                }
            } catch (error: CancellationException) {
                state.value = null
                throw error
            } catch (error: Exception) {
                val progress = (state.value as? TransferState.Running)?.progress ?: initial.progress
                val message = when {
                    error is MissingSchema -> if (error.legacy) R.string.backup_legacy_requires_rime else R.string.portable_require
                    error is BackupPasswordException -> R.string.backup_failed
                    error is UserDataManager.WrongPackage -> R.string.exception_user_data_package_name_mismatch
                    error is UserDataManager.RollbackFailed -> R.string.transfer_rollback_failed
                    error is BackupSourceError -> R.string.backup_source_error
                    progress.stage == Stage.Check -> R.string.transfer_invalid
                    progress.stage == Stage.Restore -> R.string.transfer_restore_failed
                    progress.stage == Stage.Sync || progress.stage == Stage.Stop -> R.string.transfer_engine_failed
                    else -> R.string.transfer_io_failed
                }
                val detail = if (error is BackupSourceError) progress.copy(category = error.part) else progress
                state.value = TransferState.Result(detail, message, space = error as? BackupSpace)
            }
        }
        task = running
        running.invokeOnCompletion {
            secret?.fill('\u0000')
            BackupTransfer.gate.unlock()
        }
        running.start()
    }
}
