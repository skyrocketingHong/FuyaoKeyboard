// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.TransferProgressBar
import ing.fuyaoskyrocket.ui.component.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

/** Held by the dictionary entry's ViewModel. A configuration change never starts another import. */
internal class RimeImportState(private val scope: CoroutineScope) {
    private var job: Job? = null
    val progress = MutableStateFlow<ImportProgress?>(null)
    var busy by mutableStateOf(false)
        private set
    var receipt by mutableStateOf<ImportedHistory.Receipt?>(null)
        private set
    var message by mutableIntStateOf(0)
        private set

    fun resetResult() {
        receipt = null
        message = 0
    }

    fun pickerFailed() {
        resetResult()
        message = R.string.rime_backup_picker_failed
    }

    fun start(uri: Uri?, query: WordQuery) {
        if (busy || ModelPolicy.restoring || KeyboardApplication.getInstance().isDirectBootMode ||
            HistoryImports.migration.value != null || HistoryImports.migrationFailed.value) return
        resetResult()
        busy = true
        progress.value = ImportProgress(ImportStage.Preparing)
        job = scope.launch {
            try {
                receipt = HistoryImports.importFrom(uri) { step ->
                    // Cancellation and the transition into the non-cancellable commit must be ordered.
                    synchronized(this@RimeImportState) {
                        ensureActive()
                        progress.value = step
                    }
                }
                query.text = ""
                query.order = WordOrder.Count
                query.index = 0
                query.offset = 0
                query.showMerged = true
            } catch (cancel: CancellationException) {
                message = R.string.history_import_cancelled
                throw cancel
            } catch (_: Exception) {
                message = if (uri == null && progress.value?.stage == ImportStage.Preparing)
                    R.string.history_import_no_snapshot else R.string.history_import_failed
            } finally {
                progress.value = null
                busy = false
            }
        }
    }

    @Synchronized fun cancel() {
        if (progress.value?.canCancel == true) job?.cancel()
    }
}

internal val ImportProgress.canCancel get() = stage != ImportStage.Committing

internal val ImportProgress.fraction: Float?
    get() = if (total > 0) done.coerceIn(0,total).toFloat() / total else null

@Composable
internal fun ImportResult(state: RimeImportState) {
    val summary = when {
        state.message != 0 -> stringResource(state.message)
        state.receipt != null -> with(checkNotNull(state.receipt)) {
            val changes = if (added == 0 && updated == 0) {
                stringResource(R.string.history_import_unchanged, duplicates, skipped)
            } else stringResource(R.string.history_import_result, added, updated, duplicates, skipped)
            changes + "\n" + stringResource(R.string.history_import_total, total)
        }
        else -> return
    }
    NoteText(summary, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
internal fun MigrationRetry(tools: DictionaryTools) {
    SettingsGroup {
        NoteText(stringResource(R.string.history_import_migration_error))
        SettingsAction(R.string.rime_retry, !tools.busy) {
            tools.perform { HistoryImports.migrate() }
        }
    }
}

@Composable
internal fun ImportProgressDialog(state: RimeImportState) {
    val manual by state.progress.collectAsStateWithLifecycle()
    val migration by HistoryImports.migration.collectAsStateWithLifecycle()
    val current = migration ?: manual ?: return
    val title = if (migration != null) R.string.history_import_migration else R.string.history_import_title
    FuyaoDialog(show = true, onDismissRequest = {}, title = stringResource(title)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val stage = when (current.stage) {
                ImportStage.Preparing -> R.string.history_import_preparing
                ImportStage.Reading -> R.string.history_import_reading
                ImportStage.Merging -> R.string.history_import_merging
                ImportStage.Committing -> R.string.history_import_committing
            }
            FuyaoText(stringResource(stage), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            TransferProgressBar(current.fraction)
            if (current.total > 0) {
                FuyaoText(stringResource(R.string.history_import_amount, current.done, current.total))
            } else if (current.done > 0) {
                FuyaoText(stringResource(R.string.history_import_read, current.done))
            }
            if (migration == null && manual != null && current.canCancel) {
                FuyaoTextButton(stringResource(android.R.string.cancel), state::cancel, Modifier.fillMaxWidth())
            }
        }
    }
}
