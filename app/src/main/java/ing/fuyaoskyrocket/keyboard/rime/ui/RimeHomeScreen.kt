/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.ui

import android.content.ClipData
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.rime.RimeDeployState
import ing.fuyaoskyrocket.keyboard.rime.RimeEngineState
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaInfo
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaLocation
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaState
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.InfoRow
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.ProgressRow
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.ShowMessages
import ing.fuyaoskyrocket.keyboard.utils.clipboardManager

/** The position of a disabled schema: it has no place in the enabled order. */
private const val DISABLED = -1

/** The Rime home screen: engine status, actions, schemas and the deployment panel. */
@Composable
fun RimeHomeScreen(
    viewModel: RimeViewModel,
    onOpenSchema: (String) -> Unit,
    onOpenFiles: () -> Unit,
    onOpenUpdates: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    val engine by viewModel.engine.collectAsStateWithLifecycle()
    val schemas by viewModel.schemas.collectAsStateWithLifecycle()
    val maintenance by viewModel.maintenance.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val deploy by viewModel.deploy.collectAsStateWithLifecycle()
    val deploymentLog by viewModel.deploymentLog.collectAsStateWithLifecycle()
    val pendingSchemas by viewModel.pendingSchemas.collectAsStateWithLifecycle()
    val hasPendingChanges by viewModel.hasPendingChanges.collectAsStateWithLifecycle()
    val loadFailure by viewModel.loadFailure.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    snackbarHostState.ShowMessages(viewModel.messages)
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    val deletion = (schemas as? RimeSchemaState.Ready)?.available?.firstOrNull {
        it.location == RimeSchemaLocation.SHARED && it.schemaId == deleteId
    }
    if (deletion != null) {
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text(stringResource(R.string.rime_delete_built_in, deletion.name)) },
            text = { Text(stringResource(R.string.rime_delete_built_in_message)) },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        deleteId = null
                        viewModel.deleteBundledSchema(deletion.schemaId)
                    }
                ) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteId = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

    fun copy(text: String, @StringRes messageId: Int) {
        context.clipboardManager.setPrimaryClip(
            ClipData.newPlainText(context.getString(messageId), text)
        )
        scope.launch { snackbarHostState.showSnackbar(context.getString(messageId)) }
    }

    FuyaoScreen(
        snackbarHostState = snackbarHostState,
        bottomBar = {
            if (deploy != RimeDeployState.Idle) {
                DeploymentPanel(
                    state = deploy,
                    liveLog = deploymentLog,
                    onCopy = { copy(it, R.string.rime_log_copied) },
                    onDismiss = viewModel::dismissDeployment
                )
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            EngineStatus(
                engine = engine,
                maintenance = maintenance || deploy is RimeDeployState.Running,
                loadFailure = loadFailure,
                onRetry = viewModel::retry,
                onCopyUserDirectory = { copy(it, R.string.rime_path_copied) }
            )
            HorizontalDivider()
            Actions(
                // Deploy and Sync wait until the engine is loaded, the repository is idle and
                // nothing is deploying
                engineReady = engine is RimeEngineState.Ready &&
                    !busy && deploy !is RimeDeployState.Running,
                onDeploy = viewModel::deploy,
                onSync = viewModel::sync,
                onOpenFiles = onOpenFiles,
                onOpenUpdates = onOpenUpdates,
                onOpenDiagnostics = onOpenDiagnostics
            )
            HorizontalDivider()
            Schemas(
                state = schemas,
                pending = pendingSchemas,
                hasPendingChanges = hasPendingChanges,
                applyEnabled = !busy,
                onToggle = viewModel::setSchemaEnabled,
                onMove = viewModel::moveSchema,
                onApply = viewModel::applySchemaSelection,
                onDelete = { deleteId = it },
                onRestore = viewModel::restoreBundledSchemas,
                onOpen = onOpenSchema
            )
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun EngineStatus(
    engine: RimeEngineState,
    maintenance: Boolean,
    loadFailure: String?,
    onRetry: () -> Unit,
    onCopyUserDirectory: (String) -> Unit,
) {
    val loading = engine is RimeEngineState.Unloaded || engine is RimeEngineState.Loading
    if (engine is RimeEngineState.Ready) {
        InfoRow(label = stringResource(R.string.rime_librime_version), value = engine.version)
        InfoRow(
            label = stringResource(R.string.rime_user_directory),
            value = engine.directories.userDir,
            monospace = true,
            onClickLabel = stringResource(R.string.rime_copy_user_directory),
            onClick = { onCopyUserDirectory(engine.directories.userDir) }
        )
        InfoRow(
            label = stringResource(R.string.rime_maintenance),
            value = stringResource(
                if (maintenance) R.string.rime_maintenance_in_progress
                else R.string.rime_maintenance_idle
            )
        )
    } else if (engine is RimeEngineState.Failed) {
        FailureMessage(engine.message, onRetry)
    }
    when {
        loading && loadFailure != null -> FailureMessage(
            stringResource(R.string.rime_engine_load_failed, loadFailure), onRetry
        )

        loading -> ProgressRow(stringResource(R.string.rime_loading_engine))
        loadFailure != null && engine !is RimeEngineState.Failed -> FailureMessage(
            stringResource(R.string.rime_status_failed, loadFailure), onRetry
        )
    }
}

@Composable
private fun FailureMessage(text: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
        FilledTonalButton(onClick = onRetry, modifier = Modifier.padding(top = 8.dp)) {
            Text(stringResource(R.string.rime_retry))
        }
    }
}

@Composable
private fun Actions(
    engineReady: Boolean,
    onDeploy: () -> Unit,
    onSync: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenUpdates: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilledTonalButton(onClick = onDeploy, enabled = engineReady) {
            Text(stringResource(R.string.rime_deploy))
        }
        OutlinedButton(onClick = onSync, enabled = engineReady) {
            Text(stringResource(R.string.rime_sync))
        }
        OutlinedButton(onClick = onOpenFiles) {
            Text(stringResource(R.string.rime_config_files))
        }
        OutlinedButton(onClick = onOpenUpdates) {
            Text(stringResource(R.string.rime_check_for_updates))
        }
        OutlinedButton(onClick = onOpenDiagnostics) {
            Text(stringResource(R.string.rime_hyperos_diagnostics))
        }
    }
}

/** All available schemas: the enabled ones in their order, then the disabled ones. */
@Composable
private fun Schemas(
    state: RimeSchemaState,
    pending: List<String>,
    hasPendingChanges: Boolean,
    applyEnabled: Boolean,
    onToggle: (String, Boolean) -> Unit,
    onMove: (String, Int) -> Unit,
    onApply: () -> Unit,
    onDelete: (String) -> Unit,
    onRestore: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val schemas = stringResource(R.string.rime_schemas)
    val enabled = (state as? RimeSchemaState.Ready)?.available
        ?.filter { it.schemaId in pending }
        ?.sortedBy { pending.indexOf(it.schemaId) }
        .orEmpty()
    // Apply only shows while the pending selection differs from the stored one
    val apply: (@Composable RowScope.() -> Unit)? =
        if (hasPendingChanges && state is RimeSchemaState.Ready) {
            {
                TextButton(onClick = onApply, enabled = applyEnabled && enabled.isNotEmpty()) {
                    Text(stringResource(R.string.rime_apply))
                }
            }
        } else {
            null
        }
    SectionHeader(
        title = if (state is RimeSchemaState.Ready) {
            schemas + " · " + pluralStringResource(
                R.plurals.rime_schemas_enabled_count, enabled.size, enabled.size, state.available.size
            )
        } else {
            schemas
        },
        trailing = apply
    )
    when (state) {
        is RimeSchemaState.Ready -> {
            if (hasPendingChanges && enabled.isEmpty()) {
                NoteText(stringResource(R.string.rime_keep_one_schema))
            }
            enabled.forEachIndexed { index, schema ->
                SchemaRow(
                    schema = schema,
                    position = index,
                    enabledCount = enabled.size,
                    current = state.current == schema.schemaId,
                    onToggle = onToggle,
                    onMove = onMove,
                    onDelete = onDelete.takeIf { applyEnabled && !hasPendingChanges },
                    onOpen = onOpen
                )
            }
            state.available
                .filterNot { it.schemaId in pending }
                .forEach { schema ->
                    SchemaRow(
                        schema = schema,
                        position = DISABLED,
                        enabledCount = DISABLED,
                        current = false,
                        onToggle = onToggle,
                        onMove = onMove,
                        onDelete = onDelete.takeIf { applyEnabled && !hasPendingChanges },
                        onOpen = onOpen
                    )
                }
            if (state.removedBuiltIns > 0) {
                TextButton(
                    onClick = onRestore,
                    enabled = applyEnabled && !hasPendingChanges,
                    modifier = Modifier.padding(horizontal = 8.dp)
                ) {
                    Text(stringResource(R.string.rime_restore_built_ins))
                }
            }
        }

        RimeSchemaState.Loading -> ProgressRow(stringResource(R.string.rime_loading))
        is RimeSchemaState.Unavailable -> NoteText(state.reason)
        is RimeSchemaState.Failed -> NoteText(state.message)
    }
    Spacer(modifier = Modifier.height(8.dp))
}

/**
 * One schema of the list: the checkbox, the name and the id, and for an enabled schema the
 * buttons that move it within the enabled order.
 */
@Composable
private fun SchemaRow(
    schema: RimeSchemaInfo,
    position: Int,
    enabledCount: Int,
    current: Boolean,
    onToggle: (String, Boolean) -> Unit,
    onMove: (String, Int) -> Unit,
    onDelete: ((String) -> Unit)?,
    onOpen: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = position != DISABLED,
            onCheckedChange = { onToggle(schema.schemaId, it) },
            modifier = Modifier.semantics { contentDescription = schema.name }
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(onClickLabel = stringResource(R.string.rime_show_schema)) {
                    onOpen(schema.schemaId)
                }
                .padding(vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = schema.name,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodyLarge
                )
                if (current) {
                    Text(
                        text = stringResource(R.string.rime_schema_current),
                        modifier = Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Text(
                text = schema.schemaId,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (position != DISABLED) {
            IconButton(onClick = { onMove(schema.schemaId, -1) }, enabled = position > 0) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowUp,
                    contentDescription = stringResource(R.string.rime_move_up, schema.name)
                )
            }
            IconButton(
                onClick = { onMove(schema.schemaId, 1) },
                enabled = position < enabledCount - 1
            ) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.rime_move_down, schema.name)
                )
            }
        }
        if (schema.location == RimeSchemaLocation.SHARED) {
            IconButton(
                onClick = { onDelete?.invoke(schema.schemaId) },
                enabled = onDelete != null
            ) {
                Icon(
                    painterResource(R.drawable.ic_baseline_delete_24),
                    contentDescription = stringResource(R.string.rime_delete_built_in, schema.name)
                )
            }
        }
    }
}

/** The deployment that is running or its last result, pinned below the content. */
@Composable
private fun DeploymentPanel(
    state: RimeDeployState,
    liveLog: String,
    onCopy: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val result = state as? RimeDeployState.Finished
    val log = result?.let {
        it.log.ifBlank { it.errors.joinToString("\n") }
    } ?: liveLog
    val status = when (state) {
        is RimeDeployState.Running -> stringResource(R.string.rime_deploying)
        is RimeDeployState.Finished -> if (state.success) {
            stringResource(R.string.rime_deployment_finished)
        } else {
            pluralStringResource(
                R.plurals.rime_deployment_finished_with_errors, state.errors.size, state.errors.size
            )
        }

        RimeDeployState.Idle -> ""
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider()
        if (state is RimeDeployState.Running) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = status,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium
            )
            if (result != null) {
                TextButton(onClick = { onCopy(listOf(status, log).joinToString("\n")) }) {
                    Text(stringResource(R.string.rime_copy))
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.rime_dismiss))
                }
            }
        }
        if (log.isNotBlank()) {
            SelectionContainer {
                Text(
                    text = log,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 240.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}
