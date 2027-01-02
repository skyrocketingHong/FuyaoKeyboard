// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.profiles

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.lm.validModelUrl
import ing.fuyaoskyrocket.keyboard.nativeime.DictionaryUpdates
import ing.fuyaoskyrocket.keyboard.nativeime.dictionaryKinds
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaState
import ing.fuyaoskyrocket.keyboard.rime.ui.runSafely
import ing.fuyaoskyrocket.keyboard.rime.update.DownloadProgress
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.ProgressRow
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.DictionaryInput
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.DictionaryLanguage
import ing.fuyaoskyrocket.keyboard.utils.toast
import ing.fuyaoskyrocket.ui.component.FuyaoChoicePreference
import ing.fuyaoskyrocket.ui.component.FuyaoDialog
import ing.fuyaoskyrocket.ui.component.FuyaoFormField
import ing.fuyaoskyrocket.ui.component.FuyaoSettingsGroup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Only deployed Rime schemas can be used. An empty installation must not start librime. */
internal suspend fun refreshInstalledProfiles(): Boolean {
    val hasSource = withContext(Dispatchers.IO) { RimeRepository.files.hasSchemaSource() }
    if (!hasSource) {
        Profiles.sync(emptyList())
        return false
    }
    // hasUsableSchema also publishes the enabled schemas and previous selection on the input queue.
    val usable = runSafely { RimeRepository.hasUsableSchema() }.getOrDefault(false)
    if (!usable) Profiles.sync(emptyList())
    return usable
}

internal suspend fun syncInstalledProfiles(ready: RimeSchemaState.Ready): Boolean = withContext(Dispatchers.IO) {
    val schemas = ready.available.associateBy { it.schemaId }
    val entries = ready.selected.mapNotNull { id ->
        val name = schemas[id]?.name ?: return@mapNotNull null
        if (!RimeRepository.files.hasDeployedSchema(listOf(id))) return@mapNotNull null
        InputMethodEntry("rime", name, name, id)
    }
    if (RimeRepository.schemas.value !== ready) return@withContext false
    Profiles.sync(entries, ready.current)
    entries.isNotEmpty()
}

internal class DictionaryImport : ViewModel() {
    var message by mutableIntStateOf(0)
        private set
    var progress by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    private var job: Job? = null

    // Preserve the draft across rotation without putting a private URL in saved instance state.
    var address by mutableStateOf("")
    var table by mutableStateOf("")

    fun clearSource() {
        address = ""
        table = ""
    }

    fun run(done: Int = 0, action: suspend (DownloadProgress) -> Unit) {
        if (busy) return
        busy = true
        message = R.string.profiles_importing
        progress = ""
        job = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    var last = -1L
                    action(DownloadProgress { read, total ->
                        if (total == 0L) progress = ""
                        else if (read / 1048576 != last) {
                            last = read / 1048576
                            progress = if (total > 0L) "${read * 100 / total}%" else "$last MiB"
                        }
                    })
                }
                if (done == R.string.profiles_imported) clearSource()
                message = done
            } catch (e: CancellationException) {
                message = 0
                throw e
            } catch (_: Exception) {
                message = R.string.lexicon_failed
            } finally {
                busy = false
                progress = ""
            }
        }
    }

    fun cancel() { job?.cancel() }
}

internal val kindNames = listOf(R.string.native_dictionary_base, R.string.lexicon_extended,
    R.string.lexicon_trending, R.string.lexicon_slang, R.string.lexicon_mixed, R.string.lexicon_wiki,
    R.string.lexicon_moegirl, R.string.lexicon_names, R.string.lexicon_places, R.string.lexicon_idioms,
    R.string.lexicon_poetry)

@Composable
internal fun DictionaryFeedback(importer: DictionaryImport) {
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    if (importer.busy) {
        ProgressRow(stringResource(importer.message) + " " + importer.progress, live)
        SettingsAction(android.R.string.cancel) { importer.cancel() }
    } else if (importer.message != 0) NoteText(stringResource(importer.message), live)
}

@Composable
internal fun DictionaryImportGroup(importer: DictionaryImport, enabled: Boolean, language: DictionaryLanguage? = null) {
    val context = LocalContext.current
    var dialog by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable(language) { mutableIntStateOf(language?.ordinal ?: 0) }
    var kind by rememberSaveable(language) { mutableIntStateOf(0) }
    val address = importer.address
    val method = DictionaryLanguage.entries[selected].method
    val category = dictionaryKinds[kind]
    fun add(url: String, uri: Uri?) {
        if (!enabled || importer.busy) return
        val path = importer.table.trim()
        importer.run(R.string.profiles_imported) { progress ->
            DictionaryUpdates.install(method, category, path, url, uri, progress)
        }
        dialog = false
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) add("", uri)
    }
    FuyaoSettingsGroup(stringResource(R.string.profiles_native)) {
        SettingsAction(R.string.lexicon_add, enabled && !importer.busy) {
            if (importer.message == R.string.profiles_imported) kind = 0
            dialog = true
        }
        DictionaryFeedback(importer)
    }
    fun dismiss() {
        dialog = false
        kind = 0
        importer.clearSource()
    }
    DictionaryInput {
        FuyaoDialog(show = dialog, onDismissRequest = ::dismiss, title = stringResource(R.string.lexicon_add)) {
            Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                NoteText(stringResource(R.string.profiles_import_note))
                if (language == null) FuyaoChoicePreference(
                    title = stringResource(R.string.native_dictionary_language),
                    items = DictionaryLanguage.entries.map { stringResource(it.title) },
                    selectedIndex = selected, onSelectedIndexChange = { selected = it; kind = 0 })
                if (method == "pinyin") FuyaoChoicePreference(
                    title = stringResource(R.string.lexicon_kind), items = kindNames.map { stringResource(it) },
                    selectedIndex = kind, onSelectedIndexChange = { kind = it })
                val valid = validModelUrl(address.trim()) && '#' !in address && address.length <= 4096
                FuyaoFormField(address, { importer.address = it }, Modifier.fillMaxWidth(), label = "HTTPS",
                    isError = address.isNotBlank() && !valid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next,
                        autoCorrectEnabled = false))
                FuyaoFormField(importer.table, { if (it.length <= 256) importer.table = it }, Modifier.fillMaxWidth(),
                    label = stringResource(R.string.lexicon_table),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Done, autoCorrectEnabled = false))
                SettingsAction(R.string.profiles_import, enabled && !importer.busy) {
                    runCatching { picker.launch(arrayOf("*/*")) }
                        .onFailure { context.toast(R.string.rime_backup_picker_failed) }
                }
                DialogButtons(stringResource(R.string.lexicon_download), valid && enabled && !importer.busy,
                    ::dismiss) { add(address.trim(), null) }
            }
        }
    }
}
