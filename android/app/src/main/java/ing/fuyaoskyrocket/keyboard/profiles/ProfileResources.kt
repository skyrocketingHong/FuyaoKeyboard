// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.profiles

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.nativeime.NativeLexicons
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaState
import ing.fuyaoskyrocket.keyboard.rime.ui.runSafely
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.ProgressRow
import ing.fuyaoskyrocket.keyboard.utils.toast
import ing.fuyaoskyrocket.ui.component.FuyaoSettingsGroup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
    val busy get() = message == R.string.profiles_importing

    fun install(uri: Uri) {
        if (busy) return
        message = R.string.profiles_importing
        viewModelScope.launch {
            message = try {
                withContext(Dispatchers.IO) {
                    val resolver = KeyboardApplication.getInstance().contentResolver
                    val methods = checkNotNull(resolver.openInputStream(uri)).use { NativeLexicons.install(it) }
                    check(methods.any { it in nativeMethods && NativeLexicons.available(it) })
                    Profiles.installed(methods)
                }
                R.string.profiles_imported
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                R.string.profiles_failed
            }
        }
    }
}

@Composable
internal fun DictionaryImportGroup(importer: DictionaryImport, enabled: Boolean) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && enabled) importer.install(uri)
    }
    FuyaoSettingsGroup(stringResource(R.string.profiles_native)) {
        NoteText(stringResource(R.string.profiles_import_note))
        SettingsAction(R.string.profiles_import, enabled && !importer.busy) {
            runCatching { picker.launch(arrayOf("*/*")) }
                .onFailure { context.toast(R.string.rime_backup_picker_failed) }
        }
        val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        if (importer.busy) ProgressRow(stringResource(importer.message), live)
        else if (importer.message != 0) NoteText(stringResource(importer.message), live)
    }
}
