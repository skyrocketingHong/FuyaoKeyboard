/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.ui

import android.content.ClipData
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.rime.RimeDeployState
import ing.fuyaoskyrocket.keyboard.rime.RimeEngineState
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaInfo
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaLocation
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaState
import ing.fuyaoskyrocket.keyboard.rime.selectAllRemovable
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.InfoRow
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.ProgressRow
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.ShowMessages
import ing.fuyaoskyrocket.keyboard.ui.compose.settingsScroll
import ing.fuyaoskyrocket.keyboard.utils.clipboardManager
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/** The position of a disabled schema: it has no place in the enabled order. */
private const val DISABLED = -1

private enum class SchemaStep { Select, Confirm, Restore }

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
    ) { insets ->
        Column(
            modifier = Modifier.fillMaxSize().settingsScroll()
                .verticalScroll(rememberScrollState(), overscrollEffect = null).padding(insets)
        ) {
            SettingsGroup {
                EngineStatus(
                    engine = engine,
                    maintenance = maintenance || deploy is RimeDeployState.Running,
                    loadFailure = loadFailure,
                    onRetry = viewModel::retry,
                    onCopyUserDirectory = { copy(it, R.string.rime_path_copied) }
                )
                Actions(
                    // Deploy and Sync wait until the engine is loaded, the repository is idle and
                    // nothing is deploying
                    engineReady = engine is RimeEngineState.Ready &&
                        !busy && deploy !is RimeDeployState.Running,
                    onDeploy = viewModel::deploy,
                    onSync = viewModel::sync
                )
            }
            SettingsGroup {
                SettingsAction(R.string.rime_config_files, summary = stringResource(R.string.rime_files_hint), onClick = onOpenFiles)
                SettingsAction(R.string.rime_updates, summary = stringResource(R.string.rime_updates_hint), onClick = onOpenUpdates)
                SettingsAction(R.string.rime_hyperos_diagnostics, summary = stringResource(R.string.rime_diagnostics_hint),
                    onClick = onOpenDiagnostics)
            }
            Schemas(
                state = schemas,
                pending = pendingSchemas,
                hasPendingChanges = hasPendingChanges,
                applyEnabled = !busy && !maintenance && deploy !is RimeDeployState.Running,
                onToggle = viewModel::setSchemaEnabled,
                onMove = viewModel::moveSchema,
                onApply = viewModel::applySchemaSelection,
                onDelete = viewModel::removeSchemas,
                onRestore = viewModel::restoreSchemas,
                onOpen = onOpenSchema
            )
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

/** Keep the group header and its count visible when the rows are collapsed. */
@Composable
private fun CollapsibleGroup(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    summary: String? = null,
    grouped: Boolean = true,
    content: @Composable () -> Unit,
) {
    val rows: @Composable () -> Unit = {
        BasicComponent(
            title = title, summary = summary, role = Role.Button,
            onClick = onToggle,
            onClickLabel = stringResource(if (expanded) R.string.rime_collapse else R.string.rime_expand),
            endActions = {
                val angle = animateFloatAsState(if (expanded) 180f else 0f)
                Icon(painterResource(R.drawable.gb_key_down), contentDescription = null,
                    modifier = Modifier.graphicsLayer { rotationZ = angle.value })
            }
        )
        AnimatedVisibility(visible = expanded) { Column { content() } }
    }
    if (grouped) SettingsGroup(rows) else rows()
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
    var expanded by rememberSaveable { mutableStateOf(false) }
    if (engine is RimeEngineState.Ready) {
        CollapsibleGroup(
            title = stringResource(R.string.schema_count_title, stringResource(R.string.rime_librime_version), engine.version),
            grouped = false,
            summary = stringResource(if (maintenance) R.string.rime_maintenance_in_progress else R.string.rime_maintenance_idle),
            expanded = expanded, onToggle = { expanded = !expanded }
        ) {
            InfoRow(
                label = stringResource(R.string.rime_user_directory),
                value = engine.directories.userDir,
                monospace = true,
                onClickLabel = stringResource(R.string.rime_copy_user_directory),
                onClick = { onCopyUserDirectory(engine.directories.userDir) }
            )
        }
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
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.error
        )
        TextButton(stringResource(R.string.rime_retry), onClick = onRetry, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun Actions(
    engineReady: Boolean,
    onDeploy: () -> Unit,
    onSync: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TextButton(stringResource(R.string.rime_sync), onClick = onSync,
            enabled = engineReady, modifier = Modifier.weight(1f))
        TextButton(stringResource(R.string.rime_deploy), onClick = onDeploy, enabled = engineReady,
            modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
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
    onDelete: (Set<String>) -> Unit,
    onRestore: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val schemas = stringResource(R.string.rime_schemas)
    val enabled = (state as? RimeSchemaState.Ready)?.available
        ?.filter { it.schemaId in pending }
        ?.sortedBy { pending.indexOf(it.schemaId) }
        .orEmpty()
    var visible by rememberSaveable { mutableStateOf(false) }
    var usersExpanded by rememberSaveable { mutableStateOf(false) }
    var bundledExpanded by rememberSaveable { mutableStateOf(false) }
    var step by rememberSaveable { mutableStateOf(SchemaStep.Select) }
    var chosen by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val ready = state as? RimeSchemaState.Ready
    val eligible = ready?.removable.orEmpty()
    val matching = ready?.available.orEmpty().filter { it.schemaId in chosen }
    val keepOne = enabled.any { it.schemaId !in chosen }
    val editable = applyEnabled && !hasPendingChanges && ready != null

    fun open(next: SchemaStep, id: String? = null) {
        chosen = arrayListOf<String>().apply { if (id != null) add(id) }
        step = next
        visible = true
    }

    if (ready != null) {
        SettingsGroup {
            if (hasPendingChanges) {
                TextButton(stringResource(R.string.rime_apply), onClick = onApply,
                    enabled = applyEnabled && enabled.isNotEmpty(), modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary())
            } else {
                SettingsAction(R.string.schema_batch_delete,
                    enabled = editable && ready.selectAllRemovable().isNotEmpty()) { open(SchemaStep.Select) }
                if (ready.removedCount > 0) {
                    TextButton(stringResource(R.string.schema_restore_count, ready.removedCount),
                        onClick = { open(SchemaStep.Restore) }, enabled = editable,
                        modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
    SectionHeader(
        title = if (ready == null) schemas else stringResource(
            R.string.schema_count_title, stringResource(R.string.schema_enabled_group), enabled.size.toString()
        ),
    )
    WindowDialog(
        show = visible && ready != null,
        onDismissRequest = { visible = false },
        title = when (step) {
            SchemaStep.Select -> stringResource(R.string.schema_choose_count, chosen.size)
            SchemaStep.Confirm -> stringResource(R.string.schema_confirm_count, chosen.size)
            SchemaStep.Restore -> stringResource(R.string.schema_restore_count, ready?.removedCount ?: 0)
        },
        summary = when (step) {
            SchemaStep.Select -> stringResource(R.string.schema_select_summary)
            SchemaStep.Confirm -> stringResource(R.string.schema_confirm_summary)
            SchemaStep.Restore -> stringResource(R.string.schema_restore_summary)
        }
    ) {
        Column(Modifier.fillMaxWidth()) {
            if (step == SchemaStep.Select && ready != null) {
                val all = ready.selectAllRemovable()
                val allChecked = all.isNotEmpty() && chosen.size == all.size
                TextButton(
                    text = stringResource(if (allChecked) R.string.schema_clear_selection else R.string.schema_select_all),
                    onClick = { chosen = if (allChecked) arrayListOf() else ArrayList(all) },
                    enabled = editable && all.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                )
                Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                    for (item in ready.available) {
                        val id = item.schemaId
                        val checked = id in chosen
                        val isProtected = id !in eligible
                        val last = enabled.none { it.schemaId != id && it.schemaId !in chosen }
                        CheckboxPreference(
                            title = item.name.ifEmpty { id },
                            summary = when {
                                isProtected -> stringResource(R.string.schema_protected)
                                !checked && last -> stringResource(R.string.rime_keep_one_schema)
                                else -> id
                            },
                            checked = checked,
                            enabled = editable && !isProtected && (checked || !last),
                            onCheckedChange = {
                                chosen = ArrayList(if (it) chosen + id else chosen - id)
                            }
                        )
                    }
                }
            } else if (step == SchemaStep.Confirm) {
                SelectionContainer(Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
                    Text(matching.joinToString("\n") { it.name.ifEmpty { it.schemaId } })
                }
            }
            Spacer(Modifier.height(16.dp))
            DialogButtons(
                confirm = stringResource(when (step) {
                    SchemaStep.Select -> R.string.next
                    SchemaStep.Confirm -> R.string.schema_delete_action
                    SchemaStep.Restore -> R.string.schema_restore
                }),
                enabled = editable && if (step == SchemaStep.Restore) ready.removedCount > 0
                else chosen.isNotEmpty() && keepOne && eligible.containsAll(chosen),
                destructive = step == SchemaStep.Confirm,
                dismiss = { visible = false }
            ) {
                when (step) {
                    SchemaStep.Select -> step = SchemaStep.Confirm
                    SchemaStep.Confirm -> {
                        visible = false
                        onDelete(chosen.toSet())
                    }
                    SchemaStep.Restore -> {
                        visible = false
                        onRestore()
                    }
                }
            }
        }
    }
    when (state) {
        is RimeSchemaState.Ready -> {
            if (hasPendingChanges && enabled.isEmpty()) {
                NoteText(stringResource(R.string.rime_keep_one_schema))
            }
            @Composable
            fun Rows(items: List<RimeSchemaInfo>, active: Boolean) {
                items.forEachIndexed { index, schema ->
                    val id = schema.schemaId
                    val canDelete = editable && id in eligible && enabled.any { it.schemaId != id }
                    SchemaRow(
                        schema = schema,
                        position = if (active) index else DISABLED,
                        enabledCount = enabled.size,
                        current = state.current == id,
                        interactive = applyEnabled,
                        onToggle = onToggle,
                        onMove = onMove,
                        onDelete = if (canDelete) { _ -> open(SchemaStep.Confirm, id) } else null,
                        onOpen = onOpen
                    )
                }
            }
            if (enabled.isNotEmpty()) SettingsGroup { Rows(enabled, active = true) }
            val (user, bundled) = state.available.filterNot { it.schemaId in pending }
                .partition { it.location == RimeSchemaLocation.USER }
            if (user.isNotEmpty()) {
                CollapsibleGroup(
                    stringResource(R.string.schema_count_title, stringResource(R.string.schema_user_group), user.size.toString()),
                    expanded = usersExpanded, onToggle = { usersExpanded = !usersExpanded }
                ) { Rows(user, active = false) }
            }
            if (bundled.isNotEmpty()) {
                CollapsibleGroup(
                    stringResource(R.string.schema_count_title, stringResource(R.string.schema_bundled_group), bundled.size.toString()),
                    expanded = bundledExpanded, onToggle = { bundledExpanded = !bundledExpanded }
                ) { Rows(bundled, active = false) }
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
    interactive: Boolean,
    onToggle: (String, Boolean) -> Unit,
    onMove: (String, Int) -> Unit,
    onDelete: ((String) -> Unit)?,
    onOpen: (String) -> Unit,
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                state = ToggleableState(position != DISABLED),
                enabled = interactive,
                onClick = { onToggle(schema.schemaId, position == DISABLED) },
                modifier = Modifier.padding(12.dp).semantics { contentDescription = schema.name }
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
                        style = MiuixTheme.textStyles.body1
                    )
                    if (current) {
                        Text(
                            text = stringResource(R.string.rime_schema_current),
                            modifier = Modifier.padding(start = 8.dp),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.primary
                        )
                    }
                }
                Text(
                    text = schema.schemaId,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
            }
            IconButton(onClick = { onOpen(schema.schemaId) }) {
                Icon(painterResource(R.drawable.gb_key_right), stringResource(R.string.rime_show_schema))
            }
        }
        if (position != DISABLED || onDelete != null) Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.End
        ) {
            if (position != DISABLED) {
                IconButton(onClick = { onMove(schema.schemaId, -1) }, enabled = interactive && position > 0) {
                    Icon(
                        painter = painterResource(R.drawable.gb_key_up),
                        contentDescription = stringResource(R.string.rime_move_up, schema.name)
                    )
                }
                IconButton(
                    onClick = { onMove(schema.schemaId, 1) },
                    enabled = interactive && position < enabledCount - 1
                ) {
                    Icon(
                        painter = painterResource(R.drawable.gb_key_down),
                        contentDescription = stringResource(R.string.rime_move_down, schema.name)
                    )
                }
            }
            if (onDelete != null) {
                IconButton(onClick = { onDelete(schema.schemaId) }) {
                    Icon(
                        painterResource(R.drawable.gb_key_delete),
                        contentDescription = stringResource(R.string.schema_delete_one, schema.name),
                        tint = MiuixTheme.colorScheme.error
                    )
                }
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
    var expanded by rememberSaveable { mutableStateOf(false) }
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
    Column(Modifier.navigationBarsPadding()) {
        SettingsGroup {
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
                    style = MiuixTheme.textStyles.body2
                )
                if (log.isNotBlank()) {
                    IconButton(onClick = { expanded = !expanded }) {
                        Icon(
                            painterResource(if (expanded) R.drawable.gb_key_up else R.drawable.gb_key_down),
                            stringResource(if (expanded) R.string.rime_collapse else R.string.rime_expand)
                        )
                    }
                }
                if (result != null) {
                    TextButton(stringResource(R.string.rime_copy), onClick = { onCopy(listOf(status, log).joinToString("\n")) })
                    TextButton(stringResource(R.string.rime_dismiss), onClick = onDismiss)
                }
            }
            AnimatedVisibility(visible = log.isNotBlank() && expanded) {
                SelectionContainer {
                    Text(
                        text = log,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                        style = MiuixTheme.textStyles.footnote1,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}
