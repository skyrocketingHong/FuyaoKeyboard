/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import ing.fuyaoskyrocket.keyboard.R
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
    val snackbarHostState = remember { SnackbarHostState() }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val tree = rememberRimeConfigTree(
        (config as? RimeSchemaViewModel.ConfigState.Ready)?.tree, query
    )

    FuyaoScreen(snackbarHostState = snackbarHostState) {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            if (schema == null) {
                item { NoteText(stringResource(R.string.rime_schema_not_found, schemaId)) }
            } else {
                item { SchemaMetadata(schema) }
                item {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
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
                        ) {
                            Text(stringResource(R.string.rime_use_this_schema))
                        }
                        OutlinedButton(onClick = onEditConfig) {
                            Text(stringResource(R.string.rime_edit_schema_config, schemaId))
                        }
                    }
                }
            }
            item { HorizontalDivider() }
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
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            singleLine = true,
                            label = { Text(stringResource(R.string.rime_search_config)) }
                        )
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
        value = schema.author.ifBlank { notSet }
    )
    InfoRow(label = stringResource(R.string.rime_schema_location), value = location)
    InfoRow(
        label = stringResource(R.string.rime_schema_description),
        value = schema.description.ifBlank { notSet },
        selectable = true
    )
}
