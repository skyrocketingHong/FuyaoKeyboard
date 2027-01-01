// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.rememberLazyListState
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
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.lm.HistoryImports
import ing.fuyaoskyrocket.keyboard.lm.ImportedHistory
import ing.fuyaoskyrocket.keyboard.lm.ModelPolicy
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import ing.fuyaoskyrocket.ui.component.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class HistoryImportTools : ViewModel() {
    val query = WordQuery()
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
        if (busy || ModelPolicy.restoring || KeyboardApplication.getInstance().isDirectBootMode) return
        busy = true
        message = 0
        receipt = null
        viewModelScope.launch {
            try {
                if (clear) {
                    HistoryImports.clear()
                    message = R.string.history_import_cleared
                } else receipt = HistoryImports.importFrom(source)
                query.text = ""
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
internal fun KeyboardPage.RimeHistoryPage() {
    val tools = viewModel<HistoryImportTools>(entry)
    val restoring by ModelPolicy.restoration.collectAsStateWithLifecycle()
    WithHeader(R.string.history_import_title) {
        if (restoring || KeyboardApplication.getInstance().isDirectBootMode) {
            LaunchedEffect(Unit) { tools.query.text = "" }
            SettingsScreen(privateContent = true) { PageNote(stringResource(R.string.dictionary_import_locked)) }
        } else DictionaryInput { ImportedSelections(tools) }
    }
}

@Composable
private fun ImportedSelections(tools: HistoryImportTools) {
    val snapshot by HistoryImports.snapshot.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(retry) { HistoryImports.inspect() }
    val data = snapshot.history
    val count = data?.size ?: 0
    val text = tools.query.text
    FuyaoBackHandler(text.isNotEmpty()) { tools.query.text = "" }
    var results by remember(data, text) { mutableStateOf<List<ImportedHistory.Row>?>(null) }
    LaunchedEffect(data, text) {
        if (data == null || data.size == 0) return@LaunchedEffect
        if (text.isNotBlank()) delay(160)
        results = data.browse(text)
    }

    var confirm by rememberSaveable { mutableIntStateOf(0) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) tools.perform(uri)
    }
    val prefs = AppPrefs.getInstance().keyboard
    rememberPreferenceRevision(prefs)
    SettingsScaffold(scrollState = list, allowSampling = false) { padding ->
        FuyaoLazyPage(state = list, padding = padding, safe = false) {
            item {
                SettingsGroup {
                    NoteText(stringResource(R.string.history_import_note))
                    val ready = data != null && !tools.busy
                    SettingsAction(R.string.history_import_local, ready) { confirm = R.string.history_import_local }
                    SettingsAction(R.string.history_import_file, ready) { confirm = R.string.history_import_file }
                    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    if (tools.busy) ProgressRow(stringResource(R.string.history_import_progress), live)
                    else if (tools.message != 0) NoteText(stringResource(tools.message), live)
                    else tools.receipt?.takeIf { it.total == count }?.let {
                        val report = if (it.added == 0 && it.updated == 0) {
                            stringResource(R.string.history_import_unchanged, it.duplicates, it.skipped)
                        } else stringResource(R.string.history_import_result, it.added, it.updated, it.duplicates, it.skipped)
                        NoteText(report, live)
                    }
                }
            }
            if (count > 0 || snapshot.failed) item {
                SettingsGroup {
                    if (count > 0) FuyaoSwitchPreference(stringResource(R.string.native_dictionary_use),
                        prefs.useImported.getValue(), prefs.useImported::setValue,
                        summary = stringResource(R.string.native_dictionary_use_hint), enabled = !tools.busy)
                    SettingsAction(R.string.history_import_clear, !tools.busy, destructive = true) {
                        confirm = R.string.history_import_clear
                    }
                }
            }
            when {
                snapshot.failed -> item {
                    SettingsGroup {
                        NoteText(stringResource(R.string.dictionary_import_failed))
                        SettingsAction(R.string.rime_retry, !tools.busy) { retry++ }
                    }
                }
                data == null -> item { PageProgress(stringResource(R.string.loading)) }
                count == 0 -> item { PageNote(stringResource(R.string.dictionary_import_empty)) }
                else -> {
                    item { WordSearch(tools.query, R.string.dictionary_import_search) }
                    val words = results
                    when {
                        words == null -> item { PageProgress(stringResource(R.string.loading)) }
                        words.isEmpty() -> item { PageNote(stringResource(R.string.native_dictionary_no_match)) }
                        else -> {
                            item { PageNote(stringResource(R.string.dictionary_import_matches, words.size)) }
                            items(words.size) { index ->
                                val row = words[index]
                                SettingsGroup {
                                    FuyaoPreference(row.word, summary = stringResource(R.string.dictionary_import_frequency, row.count))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirm != 0) {
        val clear = confirm == R.string.history_import_clear
        val file = confirm == R.string.history_import_file
        val prompt = when {
            clear -> stringResource(R.string.history_import_clear_note)
            file -> stringResource(R.string.history_import_files) + "\n\n" + stringResource(R.string.history_import_confirm)
            else -> stringResource(R.string.history_import_confirm)
        }
        FuyaoConfirmDialog(true, stringResource(confirm), prompt,
            stringResource(if (clear) R.string.delete else android.R.string.ok), stringResource(android.R.string.cancel), {
                confirm = 0
                if (clear) tools.perform(clear = true)
                else if (file) runCatching { picker.launch(arrayOf("*/*")) }.onFailure { tools.pickerFailed() }
                else tools.perform()
            }, { confirm = 0 })
    }
}
