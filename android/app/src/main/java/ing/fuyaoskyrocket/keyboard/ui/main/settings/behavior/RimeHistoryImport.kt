// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsDestination
import ing.fuyaoskyrocket.keyboard.lm.ModelPolicy
import ing.fuyaoskyrocket.keyboard.lm.HistoryImports
import ing.fuyaoskyrocket.keyboard.lm.ImportedHistory
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.ProgressRow
import ing.fuyaoskyrocket.ui.component.FuyaoConfirmDialog
import ing.fuyaoskyrocket.ui.component.FuyaoSettingsGroup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal class HistoryImportTools : ViewModel() {
    var busy by mutableStateOf(false)
        private set
    var receipt by mutableStateOf<ImportedHistory.Receipt?>(null)
        private set
    var message by mutableIntStateOf(0)
        private set

    fun pickerFailed() {
        receipt = null
        message = R.string.rime_backup_picker_failed
    }

    fun perform(source: Uri? = null, clear: Boolean = false) {
        if (busy) return
        busy = true
        message = 0
        receipt = null
        viewModelScope.launch {
            try {
                if (clear) {
                    HistoryImports.clear()
                    message = R.string.history_import_cleared
                } else receipt = HistoryImports.importFrom(source)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message = when {
                    clear -> R.string.history_import_clear_failed
                    source == null -> R.string.history_import_no_snapshot
                    else -> R.string.history_import_failed
                }
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun RimeHistoryImport(onBrowse: (() -> Unit)? = null) {
    val tools = viewModel<HistoryImportTools>()
    val restoring by ModelPolicy.restoration.collectAsStateWithLifecycle()
    val allowed = !restoring && !KeyboardApplication.getInstance().isDirectBootMode
    val snapshot by HistoryImports.snapshot.collectAsStateWithLifecycle()
    LaunchedEffect(allowed) { if (allowed) HistoryImports.inspect() }
    val count = snapshot.history?.size ?: 0
    var confirm by rememberSaveable { mutableIntStateOf(0) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && allowed) tools.perform(uri)
    }
    FuyaoSettingsGroup(stringResource(R.string.history_import_title)) {
        NoteText(stringResource(R.string.history_import_note))
        if (!allowed) NoteText(stringResource(R.string.dictionary_import_locked))
        else if (onBrowse != null) {
            val summary = when {
                snapshot.failed -> stringResource(R.string.dictionary_import_failed)
                snapshot.history == null -> stringResource(R.string.loading)
                else -> stringResource(R.string.history_import_count, count)
            }
            SettingsDestination(R.string.dictionary_import_browse, summary, onClick = onBrowse)
        }
        SettingsAction(R.string.history_import_local, allowed && !tools.busy) { confirm = R.string.history_import_local }
        SettingsAction(R.string.history_import_file, allowed && !tools.busy) { confirm = R.string.history_import_file }
        if (allowed && (count > 0 || snapshot.failed)) SettingsAction(R.string.history_import_clear, !tools.busy, destructive = true) {
            confirm = R.string.history_import_clear
        }
        val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        if (tools.busy) ProgressRow(stringResource(R.string.lm_busy), live)
        else if (tools.message != 0) NoteText(stringResource(tools.message), live)
        else tools.receipt?.takeIf { it.total == count }?.let {
            NoteText(stringResource(R.string.history_import_result, it.added, it.updated, it.duplicates, it.skipped), live)
        }
    }
    if (confirm != 0) {
        val clear = confirm == R.string.history_import_clear
        val file = confirm == R.string.history_import_file
        FuyaoConfirmDialog(true, stringResource(confirm),
            stringResource(if (clear) R.string.history_import_clear_note else R.string.history_import_confirm),
            stringResource(if (clear) R.string.delete else android.R.string.ok), stringResource(android.R.string.cancel), {
                confirm = 0
                if (allowed && clear) tools.perform(clear = true)
                else if (allowed && file) runCatching { picker.launch(arrayOf("*/*")) }
                    .onFailure { tools.pickerFailed() }
                else if (allowed) tools.perform()
            }, { confirm = 0 })
    }
}
