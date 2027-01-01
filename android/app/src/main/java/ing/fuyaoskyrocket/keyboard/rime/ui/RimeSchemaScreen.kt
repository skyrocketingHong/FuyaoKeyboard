/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.ui

import ing.fuyaoskyrocket.ui.component.*
import ing.fuyaoskyrocket.keyboard.input.keyboard.InputProfile
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsActionRow
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigNode
import ing.fuyaoskyrocket.keyboard.rime.RimeDeployState
import ing.fuyaoskyrocket.keyboard.rime.RimeEngineState
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaInfo
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaLocation
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.InfoRow
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.ProgressRow
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.settingsScroll
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** The effective configuration of one schema. */
class RimeSchemaViewModel(private val schemaId: String) : ViewModel() {

    sealed interface ConfigState {
        data object Loading : ConfigState
        data class Ready(val tree: RimeConfigNode.Object) : ConfigState
        data object Unavailable : ConfigState
        data class Failed(val message: String) : ConfigState
    }

    private val _config = MutableStateFlow<ConfigState>(ConfigState.Loading)
    val config: StateFlow<ConfigState> = _config.asStateFlow()

    private var loadJob: Job? = null

    init {
        // the configuration can be read once the engine is loaded, ...
        viewModelScope.launch {
            RimeRepository.engine.collect { if (it is RimeEngineState.Ready) load() }
        }
        // ... and it changes with every deployment
        viewModelScope.launch {
            RimeRepository.deploy.drop(1).collect { if (it is RimeDeployState.Finished) load() }
        }
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            // while reloading, the previous tree stays until the new one has been read
            if (_config.value !is ConfigState.Ready) _config.value = ConfigState.Loading
            runSafely { RimeRepository.readConfigTree(schemaId) }
                .onSuccess {
                    _config.value = it?.let(ConfigState::Ready) ?: ConfigState.Unavailable
                }
                .onFailure { _config.value = ConfigState.Failed(failureReason(it)) }
        }
    }
}

/** The details of one schema: its metadata, the actions and its effective configuration. */
@Composable
fun RimeSchemaScreen(
    schemaId: String,
    schema: RimeSchemaInfo?,
    config: RimeSchemaViewModel.ConfigState,
    onSelect: suspend () -> Boolean,
    onSelected: () -> Unit,
    onEditConfig: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = rememberAppSnackbarHostState()
    var selecting by rememberSaveable { mutableStateOf(false) }
    val query = rememberTextFieldState()
    val tree = rememberRimeConfigTree(
        (config as? RimeSchemaViewModel.ConfigState.Ready)?.tree, query.text.toString()
    )

    val list = rememberLazyListState()
    FuyaoScreen(snackbarHostState = snackbarHostState, scrollState = list) { insets ->
        LazyColumn(state = list, modifier = Modifier.fillMaxSize().settingsScroll(), contentPadding = insets, overscrollEffect = null) {
            if (schema == null) {
                item { NoteText(stringResource(R.string.rime_schema_not_found, schemaId)) }
            } else {
                item { SettingsGroup { SchemaMetadata(schema) } }
                item {
                    SettingsActionRow {
                        FuyaoTonalButton(stringResource(R.string.rime_edit_patch), onClick = onEditConfig,
                            modifier = Modifier.weight(1f))
                        FuyaoButton(
                            stringResource(R.string.rime_switch_to),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                selecting = true
                                scope.launch {
                                    val result = runSafely { onSelect() }
                                    selecting = false
                                    val error = result.exceptionOrNull()
                                    when {
                                        error != null -> snackbarHostState.showSnackbar(
                                            context.getString(
                                                R.string.rime_select_schema_failed, failureReason(error)
                                            )
                                        )

                                        result.getOrDefault(false) -> onSelected()
                                        // librime refused the switch
                                        else -> snackbarHostState.showSnackbar(
                                            context.getString(R.string.rime_select_schema_rejected)
                                        )
                                    }
                                }
                            },
                            enabled = !selecting
                        )
                    }
                }
            }
            item { SectionHeader(title = stringResource(R.string.rime_effective_config)) }
            when (val state = config) {
                RimeSchemaViewModel.ConfigState.Loading ->
                    item { ProgressRow(stringResource(R.string.rime_loading)) }

                RimeSchemaViewModel.ConfigState.Unavailable ->
                    item { NoteText(stringResource(R.string.rime_config_unavailable)) }

                is RimeSchemaViewModel.ConfigState.Failed ->
                    item { NoteText(stringResource(R.string.rime_config_failed, state.message)) }

                is RimeSchemaViewModel.ConfigState.Ready -> {
                    item {
                        SettingsGroup {
                            FuyaoTextField(state = query, modifier = Modifier.fillMaxWidth(),
                                lineLimits = TextFieldLineLimits.SingleLine, useLabelAsPlaceholder = true,
                                label = stringResource(R.string.rime_search_config))
                        }
                    }
                    when {
                        tree == null -> Unit
                        tree.rows.isEmpty() ->
                            item { NoteText(stringResource(R.string.rime_config_no_match)) }

                        else -> configTreeItems(tree)
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun SchemaMetadata(schema: RimeSchemaInfo) {
    val notSet = stringResource(R.string.rime_not_set)
    val location = stringResource(
        if (schema.location == RimeSchemaLocation.SHARED) R.string.rime_built_in
        else R.string.rime_user_directory
    )
    InfoRow(label = stringResource(R.string.rime_schema_name), value = schema.name.ifBlank { notSet })
    val keyboard = AppPrefs.getInstance().keyboard
    rememberPreferenceRevision(keyboard)
    val profiles = keyboard.schemaProfiles
    val saved = profiles.getValue()[schema.schemaId]
    val automatic = InputProfile.resolve(schema.schemaId, schema.name, emptyMap())
    val context = LocalContext.current
    FuyaoChoicePreference(
        title = stringResource(R.string.input_profiles),
        selected = InputProfile.entries.firstOrNull { it.name == saved }?.name.orEmpty(),
        options = listOf(
            AppPreferenceOption(
                value = "",
                title = stringResource(R.string.profile_automatic),
                summary = "${automatic.language(context)}  ${automatic.layoutLabel(context)}"
            )
        ) + InputProfile.entries.map { profile ->
            AppPreferenceOption(profile.name, profile.language(context), profile.layoutLabel(context))
        },
        onSelected = { choice, _ ->
            val values = profiles.getValue().toMutableMap()
            if (choice.isEmpty()) values.remove(schema.schemaId)
            else values[schema.schemaId] = choice
            profiles.setValue(values)
        }
    )
    val supported = ing.fuyaoskyrocket.keyboard.lm.LanguageBinding.eligible(
        schema.schemaId, schema.name, profiles.getValue())
    val excluded = keyboard.modelExclusions
    FuyaoSwitchPreference(stringResource(R.string.lm_bind_hans),
        supported && schema.schemaId !in excluded.getValue(), { enabled ->
            val values = excluded.getValue().toMutableMap()
            if (enabled) values.remove(schema.schemaId) else values[schema.schemaId] = "off"
            excluded.setValue(values)
        }, enabled = supported)
    InfoRow(
        label = stringResource(R.string.rime_schema_id),
        value = schema.schemaId,
        monospace = true
    )
    InfoRow(
        label = stringResource(R.string.rime_schema_version),
        value = schema.version.ifBlank { notSet }
    )
    InfoRow(
        label = stringResource(R.string.rime_schema_author),
        value = schema.author.ifBlank { notSet }
    )
    InfoRow(label = stringResource(R.string.rime_schema_location), value = location)
    InfoRow(
        label = stringResource(R.string.rime_schema_description),
        value = schema.description.ifBlank { notSet },
        selectable = true
    )
}
