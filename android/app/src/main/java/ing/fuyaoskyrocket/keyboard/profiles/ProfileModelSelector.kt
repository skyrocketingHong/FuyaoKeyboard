// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.profiles

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.lm.ModelChoice
import ing.fuyaoskyrocket.keyboard.lm.TextModels
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.ui.component.AppPreferenceOption
import ing.fuyaoskyrocket.ui.component.FuyaoChoicePreference
import kotlinx.coroutines.CancellationException

@Composable
private fun installedModels(): List<ModelChoice>? {
    val revision by TextModels.inventoryRevision.collectAsStateWithLifecycle()
    val choices by produceState<List<ModelChoice>?>(null, revision) {
        value = try {
            TextModels.choices()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            emptyList()
        }
    }
    return choices
}

@Composable
internal fun InstalledModelsNote() {
    val revision by Profiles.revision.collectAsStateWithLifecycle()
    LaunchedEffect(revision) { TextModels.inspect(onlyIfChanged = true) }
    val installed = installedModels() ?: return
    if (installed.any { it.debug }) NoteText(stringResource(R.string.lm_debug_installed,
        installed.count { it.debug }))
}

@Composable
internal fun ProfileModelSelector(modelId: String, onSelected: (String) -> Unit) {
    val installed = installedModels() ?: return
    val options = mutableListOf(AppPreferenceOption("", stringResource(R.string.lm_follow_default),
        installed.firstOrNull()?.let { it.version.ifEmpty { it.id.take(12) } } ?: stringResource(R.string.lm_absent)))
    for (choice in installed) {
        val title = choice.version.ifEmpty { "FuyaoKeyboardLM" }
        val label = if (choice.debug) stringResource(R.string.lm_debug_step, title, choice.step) else title
        options += AppPreferenceOption(choice.id, label, choice.id.take(12))
    }
    if (options.none { it.value == modelId }) {
        options += AppPreferenceOption(modelId, stringResource(R.string.lm_pinned_missing), modelId.take(12))
        NoteText(stringResource(R.string.lm_pinned_missing_note))
    }
    FuyaoChoicePreference(
        title = stringResource(R.string.lm_profile_model), selected = modelId, options = options,
        onSelected = { id, _ -> onSelected(id) }
    )
}
