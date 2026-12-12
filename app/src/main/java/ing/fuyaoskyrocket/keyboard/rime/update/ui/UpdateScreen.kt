/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.update.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.rime.update.UpdateState
import ing.fuyaoskyrocket.keyboard.rime.update.isValidProxyPrefix
import ing.fuyaoskyrocket.keyboard.rime.update.ui.UpdateViewModel.SourceErrors
import ing.fuyaoskyrocket.keyboard.rime.update.ui.UpdateViewModel.SourceInfo
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.InfoRow
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader

/**
 * The Updates screen: the sources, the proxy prefix, the versions of the selected source and the
 * actions.
 */
@Composable
fun UpdateScreen(viewModel: UpdateViewModel, onPickZip: () -> Unit, onPickDirectory: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val sources by viewModel.sources.collectAsStateWithLifecycle()
    val selectedId by viewModel.selectedSourceId.collectAsStateWithLifecycle()
    val resultSourceId by viewModel.resultSourceId.collectAsStateWithLifecycle()
    val failureTitle by viewModel.failureTitle.collectAsStateWithLifecycle()
    val localVersions by viewModel.localVersions.collectAsStateWithLifecycle()
    val proxyPrefix by viewModel.proxyPrefix.collectAsStateWithLifecycle()
    val addingSource by viewModel.addingSource.collectAsStateWithLifecycle()
    val sourceName by viewModel.newSourceName.collectAsStateWithLifecycle()
    val sourceRepository by viewModel.newSourceRepository.collectAsStateWithLifecycle()
    val sourceAssetPattern by viewModel.newSourceAssetPattern.collectAsStateWithLifecycle()
    val sourceErrors by viewModel.sourceErrors.collectAsStateWithLifecycle()

    val inProgress = state.isInProgress
    // the outcome of a check only tells about the source it was made for
    val resultIsForSelected = resultSourceId == selectedId
    val upToDate = resultIsForSelected && state is UpdateState.UpToDate
    val updateAvailable = resultIsForSelected && state is UpdateState.UpdateAvailable
    val installed = localVersions?.get(selectedId)
    val selected = sources.firstOrNull { it.id == selectedId }
    val proxyTrimmed = proxyPrefix.trim()
    val proxyInvalid = proxyTrimmed.isNotEmpty() && !isValidProxyPrefix(proxyTrimmed)

    FuyaoScreen {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            SectionHeader(title = stringResource(R.string.rime_update_sources))
            for (source in sources) {
                SourceRow(
                    source = source,
                    selected = source.id == selectedId,
                    enabled = !inProgress,
                    onSelect = { viewModel.selectSource(source.id) },
                    // the built-in source cannot be removed
                    onRemove = if (source.builtIn) null else ({ viewModel.removeSource(source.id) })
                )
            }
            TextButton(
                onClick = viewModel::showAddSource,
                enabled = !inProgress,
                modifier = Modifier.padding(start = 8.dp)
            ) {
                Text(stringResource(R.string.rime_add_source))
            }
            HorizontalDivider()
            OutlinedTextField(
                value = proxyPrefix,
                onValueChange = viewModel::setProxyPrefix,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                label = { Text(stringResource(R.string.rime_proxy_prefix)) },
                placeholder = { Text(stringResource(R.string.rime_proxy_prefix_placeholder)) },
                supportingText = if (proxyInvalid) {
                    { Text(stringResource(R.string.rime_proxy_prefix_invalid)) }
                } else {
                    null
                },
                singleLine = true,
                isError = proxyInvalid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
            )
            HorizontalDivider()
            if (selected != null) SectionHeader(title = selected.displayName)
            val installedText = when {
                localVersions == null -> stringResource(R.string.rime_loading)
                installed != null -> installed.toString()
                else -> stringResource(R.string.rime_not_installed)
            }
            InfoRow(
                label = stringResource(R.string.rime_installed_version),
                value = installedText,
                monospace = true
            )
            val outcome: Pair<String, Int>? = when (val current = state) {
                is UpdateState.UpToDate -> if (resultIsForSelected) {
                    current.version.toString() to R.string.rime_up_to_date
                } else {
                    null
                }

                is UpdateState.UpdateAvailable -> if (resultIsForSelected) {
                    current.latest.toString() to R.string.rime_update_available
                } else {
                    null
                }

                is UpdateState.LocalNewer -> if (resultIsForSelected) {
                    current.latest.toString() to R.string.rime_local_newer
                } else {
                    null
                }

                else -> null
            }
            outcome?.let { (version, text) ->
                InfoRow(
                    label = stringResource(R.string.rime_latest_version),
                    value = version + " · " + stringResource(text),
                    monospace = true
                )
            }
            UpdateProgress(state, failureTitle)
            HorizontalDivider()
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = viewModel::check, enabled = !inProgress) {
                    Text(stringResource(R.string.rime_check))
                }
                Button(
                    onClick = { if (upToDate) viewModel.reinstallFullPackage() else viewModel.update() },
                    // without a check result only an uninstalled source can be updated
                    enabled = !inProgress &&
                        (updateAvailable || upToDate || (localVersions != null && installed == null))
                ) {
                    Text(
                        stringResource(
                            if (upToDate) R.string.rime_reinstall_full_package else R.string.rime_update
                        )
                    )
                }
                OutlinedButton(onClick = onPickZip, enabled = !inProgress) {
                    Text(stringResource(R.string.rime_import_zip))
                }
                OutlinedButton(onClick = onPickDirectory, enabled = !inProgress) {
                    Text(stringResource(R.string.rime_import_directory))
                }
                if (state.canCancel) {
                    TextButton(onClick = viewModel::cancel) {
                        Text(stringResource(R.string.rime_cancel))
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (addingSource) {
        AddSourceDialog(
            name = sourceName,
            repository = sourceRepository,
            assetPattern = sourceAssetPattern,
            errors = sourceErrors,
            onNameChange = { viewModel.newSourceName.value = it },
            onRepositoryChange = { viewModel.newSourceRepository.value = it },
            onAssetPatternChange = { viewModel.newSourceAssetPattern.value = it },
            onAdd = viewModel::addSource,
            onDismiss = { viewModel.addingSource.value = false }
        )
    }
}

/** One source: the radio button selects it, the delete button removes a generic one. */
@Composable
private fun SourceRow(
    source: SourceInfo,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    onRemove: (() -> Unit)?,
) {
    val detail = if (source.builtIn) stringResource(R.string.rime_built_in)
    else "${source.repository} · ${source.assetPattern}"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect, enabled = enabled)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 8.dp)
        ) {
            Text(text = source.displayName, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (onRemove != null) {
            IconButton(onClick = onRemove, enabled = enabled) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = stringResource(R.string.rime_remove_source, source.displayName)
                )
            }
        }
    }
}

/** The job that is running, or the result of the last one. */
@Composable
private fun UpdateProgress(state: UpdateState, failureTitle: Int?) {
    when (val current = state) {
        UpdateState.Checking -> StatusLine(stringResource(R.string.rime_checking))
        UpdateState.Importing -> StatusLine(stringResource(R.string.rime_importing))
        is UpdateState.Downloading -> {
            val context = LocalContext.current
            val sizeKnown = current.total > 0
            val text = if (sizeKnown) {
                stringResource(
                    R.string.rime_downloading_bytes,
                    Formatter.formatShortFileSize(context, current.bytes),
                    Formatter.formatShortFileSize(context, current.total)
                )
            } else {
                stringResource(R.string.rime_downloading)
            }
            StatusLine(text, progress = if (sizeKnown) current.progress else null)
        }

        UpdateState.Installing -> StatusLine(stringResource(R.string.rime_installing))
        UpdateState.Deploying -> StatusLine(stringResource(R.string.rime_deploying))
        is UpdateState.Success -> ResultRow(
            title = stringResource(
                if (current.wasDiff) R.string.rime_update_installed_diff
                else R.string.rime_update_installed_full,
                current.target.toString()
            ),
            isError = false,
            message = null,
            details = null
        )

        is UpdateState.Failed -> ResultRow(
            title = stringResource(failureTitle ?: R.string.rime_update_failed),
            isError = true,
            message = current.error.message ?: current.error.javaClass.simpleName,
            details = current.error.stackTraceToString()
        )

        else -> Unit
    }
}

/** A progress bar and the status; the bar is determinate when [progress] is known. */
@Composable
private fun StatusLine(text: String, progress: Float? = null) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (progress == null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

/** How a job ended. A failure shows its message, and its stack on demand. */
@Composable
private fun ResultRow(title: String, isError: Boolean, message: String?, details: String?) {
    var showDetails by rememberSaveable(details) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 12.dp, end = 16.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )
        if (message != null) {
            Text(
                text = message,
                modifier = Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (details != null) {
            TextButton(
                onClick = { showDetails = !showDetails },
                modifier = Modifier.padding(top = 4.dp)
            ) {
                Text(stringResource(if (showDetails) R.string.rime_hide_details else R.string.rime_details))
            }
            if (showDetails) {
                SelectionContainer {
                    Text(
                        text = details,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}

@Composable
private fun AddSourceDialog(
    name: String,
    repository: String,
    assetPattern: String,
    errors: SourceErrors,
    onNameChange: (String) -> Unit,
    onRepositoryChange: (String) -> Unit,
    onAssetPatternChange: (String) -> Unit,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onAdd) {
                Text(stringResource(R.string.rime_add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.rime_cancel))
            }
        },
        title = { Text(stringResource(R.string.rime_add_source)) },
        text = {
            // the dialog is shorter than its fields once the soft keyboard is shown
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = onNameChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.rime_source_display_name)) },
                    singleLine = true
                )
                OutlinedTextField(
                    value = repository,
                    onValueChange = onRepositoryChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.rime_source_repository)) },
                    placeholder = { Text(stringResource(R.string.rime_source_repo_hint)) },
                    supportingText = if (errors.repository) {
                        { Text(stringResource(R.string.rime_source_repo_invalid)) }
                    } else {
                        null
                    },
                    singleLine = true,
                    isError = errors.repository,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                )
                OutlinedTextField(
                    value = assetPattern,
                    onValueChange = onAssetPatternChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.rime_source_asset_pattern)) },
                    placeholder = { Text(stringResource(R.string.rime_source_asset_hint)) },
                    supportingText = {
                        Text(stringResource(
                            if (errors.assetPattern) R.string.rime_source_asset_invalid
                            else R.string.rime_source_date_tags
                        ))
                    },
                    singleLine = true,
                    isError = errors.assetPattern,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii)
                )
                if (errors.exists) {
                    Text(
                        text = stringResource(R.string.rime_source_exists),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    )
}
