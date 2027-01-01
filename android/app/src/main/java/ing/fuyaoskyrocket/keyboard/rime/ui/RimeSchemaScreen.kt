/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.ui

import ing.fuyaoskyrocket.ui.component.*

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsDestination
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigNode
import ing.fuyaoskyrocket.keyboard.rime.RimeDeployState
import ing.fuyaoskyrocket.keyboard.rime.RimeEngineState
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaInfo
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaLocation
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaState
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
    resources: RimeSchemaState,
    config: RimeSchemaViewModel.ConfigState,
    onEditConfig: () -> Unit,
) {
    val query = rememberTextFieldState()
    val tree = rememberRimeConfigTree(
        (config as? RimeSchemaViewModel.ConfigState.Ready)?.tree, query.text.toString()
    )

    val list = rememberLazyListState()
    FuyaoScreen(scrollState = list) { insets ->
        LazyColumn(state = list, modifier = Modifier.fillMaxSize().settingsScroll(), contentPadding = insets, overscrollEffect = null) {
            if (schema == null) {
                item {
                    when (resources) {
                        RimeSchemaState.Loading -> ProgressRow(stringResource(R.string.rime_loading))
                        is RimeSchemaState.Unavailable -> NoteText(resources.reason)
                        is RimeSchemaState.Failed -> NoteText(resources.message)
                        is RimeSchemaState.Ready -> NoteText(stringResource(R.string.rime_schema_not_found, schemaId))
                    }
                }
                return@LazyColumn
            }
            item {
                SettingsGroup {
                    SchemaMetadata(schema)
                    SettingsDestination(R.string.rime_edit_patch, stringResource(R.string.rime_shared_patch_hint),
                        onClick = onEditConfig)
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
        value = schema.displayAuthor.ifBlank { notSet }
    )
    InfoRow(label = stringResource(R.string.rime_schema_location), value = location)
    InfoRow(
        label = stringResource(R.string.rime_schema_description),
        value = schema.description.ifBlank { notSet },
        selectable = true
    )
}
