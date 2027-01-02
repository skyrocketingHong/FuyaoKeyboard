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
import ing.fuyaoskyrocket.keyboard.nativeime.fuyaoDictionaryKind
import ing.fuyaoskyrocket.keyboard.nativeime.latestDictionaryLink
import ing.fuyaoskyrocket.keyboard.nativeime.validDictionaryName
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
import ing.fuyaoskyrocket.ui.component.FuyaoSwitchPreference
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
    var customName by mutableStateOf("")
    var automatic by mutableStateOf(true)
    var renameDraft by mutableStateOf<String?>(null)

    fun clearSource() {
        address = ""
        table = ""
        customName = ""
        automatic = true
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
    if (importer.busy && importer.message != 0) {
        ProgressRow(stringResource(importer.message) + " " + importer.progress, live)
        SettingsAction(android.R.string.cancel) { importer.cancel() }
    } else if (importer.message != 0) NoteText(stringResource(importer.message), live)
}

@Composable
internal fun DictionarySourcePicker(
    importer: DictionaryImport, enabled: Boolean, language: DictionaryLanguage? = null,
    scheme: @Composable () -> Unit
) {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    FuyaoSettingsGroup(stringResource(R.string.profiles_add_sources)) {
        FuyaoChoicePreference(
            title = stringResource(R.string.lexicon_mode),
            items = listOf(stringResource(R.string.lexicon_dict), stringResource(R.string.lexicon_scheme)),
            selectedIndex = mode, onSelectedIndexChange = { mode = it },
            enabled = enabled && !importer.busy
        )
    }
    if (mode == 0) DictionaryImportGroup(importer, enabled, language) else scheme()
}

@Composable
internal fun DictionaryNameField(value: String, onChange: (String) -> Unit) {
    val valid = validDictionaryName(value)
    FuyaoFormField(value, onChange, Modifier.fillMaxWidth(), label = stringResource(R.string.lexicon_name),
        isError = !valid, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done))
    NoteText(stringResource(if (valid) R.string.lexicon_name_hint else R.string.lexicon_name_error))
}

@Composable
private fun DictionaryImportGroup(importer: DictionaryImport, enabled: Boolean, language: DictionaryLanguage?) {
    val context = LocalContext.current
    var dialog by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable(language) { mutableIntStateOf(language?.ordinal ?: 0) }
    var kind by rememberSaveable(language) { mutableIntStateOf(0) }
    var chooseTable by rememberSaveable(language) { mutableStateOf(false) }
    val address = importer.address.trim()
    val latest = remember(address) { latestDictionaryLink(address) }
    val official = remember(address) { fuyaoDictionaryKind(address) }
    val method = (language ?: DictionaryLanguage.entries[selected]).method
    val category = if (method == "pinyin") dictionaryKinds[kind] else "base"
    val validName = validDictionaryName(importer.customName)
    val table = if (chooseTable) importer.table.trim() else ""
    val ready = enabled && !importer.busy && validName && (!chooseTable || table.isNotEmpty())
    fun changeAddress(raw: String) {
        importer.address = raw
        fuyaoDictionaryKind(raw.trim())?.let {
            if (language == null) selected = DictionaryLanguage.Mandarin.ordinal
            kind = dictionaryKinds.indexOf(it)
            chooseTable = false
        }
    }
    fun add(url: String, uri: Uri?) {
        if (!ready) return
        val name = importer.customName
        val updates = if (uri == null) latest == null && importer.automatic else null
        importer.run(R.string.profiles_imported) { progress ->
            DictionaryUpdates.install(method, category, table, url, uri, progress,
                customName = name, autoUpdate = updates)
        }
        dialog = false
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) add("", uri)
    }
    FuyaoSettingsGroup(stringResource(R.string.profiles_native)) {
        SettingsAction(R.string.lexicon_add, enabled && !importer.busy) {
            if (importer.message == R.string.profiles_imported) {
                kind = 0
                chooseTable = false
            }
            dialog = true
        }
        DictionaryFeedback(importer)
    }
    fun dismiss() {
        dialog = false
        kind = 0
        chooseTable = false
        importer.clearSource()
    }
    DictionaryInput {
        FuyaoDialog(show = dialog, onDismissRequest = ::dismiss, title = stringResource(R.string.lexicon_dict)) {
            Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                NoteText(stringResource(R.string.lexicon_simple))
                if (language == null) FuyaoChoicePreference(
                    title = stringResource(R.string.native_dictionary_language),
                    items = DictionaryLanguage.entries.map { stringResource(it.title) },
                    selectedIndex = selected, onSelectedIndexChange = { selected = it; kind = 0 })
                val valid = validModelUrl(address) && '#' !in address && address.length <= 4096 &&
                    (official == null || method == "pinyin")
                FuyaoFormField(importer.address, ::changeAddress, Modifier.fillMaxWidth(), label = "HTTPS",
                    isError = address.isNotBlank() && !valid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next,
                        autoCorrectEnabled = false))
                if (method == "pinyin") FuyaoChoicePreference(
                    title = stringResource(R.string.lexicon_kind), items = kindNames.map { stringResource(it) },
                    selectedIndex = kind, onSelectedIndexChange = { kind = it })
                DictionaryNameField(importer.customName) { importer.customName = it }
                if (latest != null) {
                    NoteText(stringResource(R.string.lexicon_fixed))
                    SettingsAction(R.string.lexicon_follow) { changeAddress(latest) }
                } else if (valid) {
                    FuyaoSwitchPreference(stringResource(R.string.lexicon_auto_item), importer.automatic,
                        { importer.automatic = it })
                    if (importer.automatic && !DictionaryUpdates.automatic) NoteText(stringResource(R.string.lexicon_auto_off))
                }
                if (official == null) {
                    FuyaoSwitchPreference(stringResource(R.string.lexicon_table_toggle), chooseTable, { chooseTable = it })
                    if (chooseTable) FuyaoFormField(importer.table, { if (it.length <= 256) importer.table = it },
                        Modifier.fillMaxWidth(), label = stringResource(R.string.lexicon_table),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Done, autoCorrectEnabled = false))
                }
                SettingsAction(R.string.profiles_import, ready) {
                    runCatching { picker.launch(arrayOf("*/*")) }
                        .onFailure { context.toast(R.string.rime_backup_picker_failed) }
                }
                DialogButtons(stringResource(R.string.lexicon_save), valid && ready, ::dismiss) { add(address, null) }
            }
        }
    }
}
