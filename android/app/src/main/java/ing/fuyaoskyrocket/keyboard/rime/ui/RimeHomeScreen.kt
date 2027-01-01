/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.ui

import ing.fuyaoskyrocket.ui.app.NavigationTitleSource
import ing.fuyaoskyrocket.ui.app.linkTitle
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
import ing.fuyaoskyrocket.keyboard.ui.compose.ReorderRows
import androidx.compose.foundation.ScrollState

import android.content.ClipData
import androidx.annotation.StringRes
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsActionRow
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsDestination
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.rime.RimeDeployState
import ing.fuyaoskyrocket.keyboard.rime.RimeEngineState
import ing.fuyaoskyrocket.keyboard.profiles.Profiles
import ing.fuyaoskyrocket.keyboard.profiles.profileSnapshot
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaInfo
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription

private enum class SchemaStep { Select, Confirm, Restore }

/** The Rime home screen: engine status, actions, schemas and the deployment panel. */
@Composable
fun RimeHomeScreen(
    viewModel: RimeViewModel,
    onOpenSchema: (String) -> Unit,
    onOpenFiles: () -> Unit,
    onOpenUpdates: () -> Unit,
    onBackup: () -> Unit,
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
    val snackbarHostState = rememberAppSnackbarHostState()
    snackbarHostState.ShowMessages(viewModel.messages)
    fun copy(text: String, @StringRes messageId: Int) {
        context.clipboardManager.setPrimaryClip(
            ClipData.newPlainText(context.getString(messageId), text)
        )
        scope.launch { snackbarHostState.showSnackbar(context.getString(messageId)) }
    }

    val scroll = rememberScrollState()
    // Keep membership stable through transient deployment/loading states.
    val ready = schemas as? RimeSchemaState.Ready
    var confirmed by remember { mutableStateOf(emptyList<String>()) }
    val ids = ready?.available?.map { it.schemaId }
    LaunchedEffect(ids) { if (ids != null) confirmed = ids }
    val exits = rememberDeleteEffects(ids ?: confirmed)
    FuyaoScreen(
        scrollState = scroll,
        snackbarHostState = snackbarHostState,
        bottomBar = {
            if (deploy != RimeDeployState.Idle) {
                DeploymentPanel(
                    state = deploy,
                    liveLog = deploymentLog,
                    onCopy = { copy(it, R.string.rime_log_copied) },
                    canClear = !busy && !maintenance,
                    onClear = viewModel::clearDeploymentLog,
                    onDismiss = viewModel::dismissDeployment
                )
            }
        },
    ) { insets ->
        Column(
            modifier = Modifier.fillMaxSize().settingsScroll().deleteViewport(exits)
                .verticalScroll(scroll, overscrollEffect = null).padding(insets)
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
                SettingsDestination(R.string.rime_config_files, summary = stringResource(R.string.rime_files_hint), onClick = onOpenFiles)
                SettingsDestination(R.string.rime_updates, summary = stringResource(R.string.rime_updates_hint), onClick = onOpenUpdates)
                SettingsDestination(R.string.export_user_data, onClick = onBackup)
            }
            Schemas(
                exits = exits,
                scroll = scroll,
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
        val toggleLabel = stringResource(if (expanded) R.string.rime_collapse else R.string.rime_expand)
        FuyaoPreference(
            title, Modifier.semantics { stateDescription = toggleLabel; role = Role.Button },
            summary = summary, onClick = onToggle, trailing = { DisclosureArrow(expanded) }
        )
        DisclosureContent(expanded) { Column { content() } }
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
            .fillMaxWidth().FuyaoSettingsSurface()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        FuyaoText(
            text = text,
            style = AppUiTheme.textStyles.body,
            color = AppUiTheme.errorText
        )
        FuyaoTonalButton(stringResource(R.string.rime_retry), onClick = onRetry, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun Actions(
    engineReady: Boolean,
    onDeploy: () -> Unit,
    onSync: () -> Unit,
) {
    SettingsActionRow {
        FuyaoTonalButton(stringResource(R.string.rime_sync), onClick = onSync,
            enabled = engineReady, modifier = Modifier.weight(1f))
        FuyaoButton(stringResource(R.string.rime_deploy), onClick = onDeploy, enabled = engineReady,
            modifier = Modifier.weight(1f))
    }
}

/** All available schemas: the enabled ones in their order, then the disabled ones. */
@Composable
private fun Schemas(
    exits: DeleteEffects,
    scroll: ScrollState,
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
    var step by rememberSaveable { mutableStateOf(SchemaStep.Select) }
    var individual by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val ready = state as? RimeSchemaState.Ready
    val eligible = ready?.removable.orEmpty()
    val matching = ready?.available.orEmpty().filter { it.schemaId in chosen }
    val keepOne = enabled.any { it.schemaId !in chosen }
    val editable = applyEnabled && !hasPendingChanges && ready != null

    fun open(next: SchemaStep, id: String? = null) {
        individual = id != null
        chosen = arrayListOf<String>().apply { if (id != null) add(id) }
        step = next
        visible = true
    }

    if (ready != null) {
        SettingsGroup {
            SettingsActionRow {
                if (hasPendingChanges) {
                    FuyaoButton(stringResource(R.string.rime_apply), onClick = onApply,
                        enabled = applyEnabled && enabled.isNotEmpty(), modifier = Modifier.weight(1f))
                } else {
                    FuyaoOutlinedButton(stringResource(R.string.schema_batch_delete),
                        onClick = { open(SchemaStep.Select) }, modifier = Modifier.weight(1f),
                        enabled = editable && ready.selectAllRemovable().isNotEmpty())
                    if (ready.removedCount > 0) {
                        FuyaoTonalButton(stringResource(R.string.schema_restore_count, ready.removedCount),
                            onClick = { open(SchemaStep.Restore) }, enabled = editable,
                            modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
    SectionHeader(
        title = if (ready == null) schemas else stringResource(
            R.string.schema_count_title, stringResource(R.string.schema_enabled_group), enabled.size.toString()
        ),
    )
    FuyaoDialog(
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
                FuyaoTonalButton(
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
                        val canChange = editable && !isProtected && (checked || !last)
                        FuyaoPreference(
                            title = item.name.ifEmpty { id },
                            modifier = Modifier.toggleable(checked, canChange, Role.Checkbox) {
                                chosen = ArrayList(if (it) chosen + id else chosen - id)
                            },
                            summary = when {
                                isProtected -> stringResource(R.string.schema_protected)
                                !checked && last -> stringResource(R.string.rime_keep_one_schema)
                                else -> id
                            },
                            trailing = { FuyaoCheckbox(checked, null, enabled = canChange) }
                        )
                    }
                }
            } else if (step == SchemaStep.Confirm) {
                SelectionContainer(Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
                    FuyaoText(matching.joinToString("\n") { it.name.ifEmpty { it.schemaId } })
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
                        if (individual) chosen.singleOrNull()?.let { exits.capture(it) }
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
            profileSnapshot()
            val activeId = Profiles.current()?.schemaId
            NoteText(stringResource(R.string.profiles_rime_order))
            if (hasPendingChanges && enabled.isEmpty()) {
                NoteText(stringResource(R.string.rime_keep_one_schema))
            }
            @Composable
            fun Entry(schema: RimeSchemaInfo, active: Boolean) {
                val id = schema.schemaId
                val canDelete = editable && id in eligible && enabled.any { it.schemaId != id }
                SchemaRow(exits, schema, active, activeId == id, applyEnabled, onToggle,
                    if (canDelete) { _ -> open(SchemaStep.Confirm, id) } else null, onOpen)
            }
            if (enabled.isNotEmpty()) SettingsGroup {
                ReorderRows(enabled, scroll, applyEnabled, { it.name },
                    { schema, step -> onMove(schema.schemaId, step) }) { schema ->
                    Entry(schema, true)
                }
            }
            val user = state.available.filterNot { it.schemaId in pending }
            if (user.isNotEmpty()) {
                CollapsibleGroup(
                    stringResource(R.string.schema_count_title, stringResource(R.string.schema_user_group), user.size.toString()),
                    expanded = usersExpanded, onToggle = { usersExpanded = !usersExpanded }
                ) { user.forEach { Entry(it, false) } }
            }
        }

        RimeSchemaState.Loading -> ProgressRow(stringResource(R.string.rime_loading))
        is RimeSchemaState.Unavailable -> NoteText(state.reason)
        is RimeSchemaState.Failed -> NoteText(state.message)
    }
    Spacer(modifier = Modifier.height(8.dp))
}

/** The drag handle belongs to the enabled list. The checkbox only changes membership. */
@Composable
private fun SchemaRow(
    exits: DeleteEffects,
    schema: RimeSchemaInfo,
    active: Boolean,
    current: Boolean,
    interactive: Boolean,
    onToggle: (String, Boolean) -> Unit,
    onDelete: ((String) -> Unit)?,
    onOpen: (String) -> Unit,
) {
    NavigationTitleSource({ onOpen(schema.schemaId) }) { open ->
        Column(Modifier.deleteRow(exits, schema.schemaId).then(if (active) Modifier else Modifier.FuyaoSettingsSurface())) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FuyaoCheckbox(
                    checked = active,
                    enabled = interactive,
                    onCheckedChange = { onToggle(schema.schemaId, it) },
                    modifier = Modifier.padding(12.dp).semantics { contentDescription = schema.name }
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClickLabel = stringResource(R.string.rime_show_schema), onClick = open)
                        .padding(vertical = 8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FuyaoText(
                            text = schema.name,
                            modifier = Modifier.weight(1f, fill = false).linkTitle(),
                            style = AppUiTheme.textStyles.body
                        )
                        if (current) {
                            FuyaoText(
                                text = stringResource(R.string.rime_schema_current),
                                modifier = Modifier.padding(start = 8.dp),
                                style = AppUiTheme.textStyles.metadata,
                                color = AppUiTheme.palette.accent
                            )
                        }
                    }
                    FuyaoText(
                        text = schema.schemaId,
                        style = AppUiTheme.textStyles.body,
                        color = AppUiTheme.palette.muted
                    )
                }
                if (onDelete != null) {
                    FuyaoIconButton(onClick = { onDelete(schema.schemaId) }) {
                        FuyaoIcon(
                            ImageVector.vectorResource(R.drawable.ic_ms_delete),
                            contentDescription = stringResource(R.string.schema_delete_one, schema.name),
                            tint = AppUiTheme.errorText
                        )
                    }
                }
                FuyaoIconButton(onClick = open) {
                    FuyaoIcon(ImageVector.vectorResource(R.drawable.ic_ms_chevron_right), stringResource(R.string.rime_show_schema))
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
    canClear: Boolean,
    onClear: (RimeDeployState.Finished) -> Unit,
    onDismiss: () -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val result = state as? RimeDeployState.Finished
    var confirming by remember(result, canClear) { mutableStateOf(false) }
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
    Column {
        SettingsGroup {
            if (state is RimeDeployState.Running) {
                FuyaoLinearProgress(modifier = Modifier.fillMaxWidth())
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth().FuyaoSettingsSurface()
                    .padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FuyaoText(
                    text = status,
                    modifier = Modifier.weight(1f),
                    style = AppUiTheme.textStyles.body
                )
                if (log.isNotBlank()) {
                    val label = stringResource(if (expanded) R.string.rime_collapse else R.string.rime_expand)
                    FuyaoIconButton(onClick = { expanded = !expanded },
                        modifier = Modifier.semantics { contentDescription = label }) {
                        DisclosureArrow(expanded)
                    }
                }
                if (result != null) {
                    FuyaoToolbarAction(ImageVector.vectorResource(R.drawable.ic_ms_content_copy), stringResource(R.string.rime_copy),
                        { onCopy(listOf(status, log).joinToString("\n")) })
                    FuyaoToolbarAction(AppSymbol.Delete, stringResource(R.string.rime_clear_log),
                        { confirming = true }, enabled = canClear)
                    FuyaoTextButton(stringResource(R.string.rime_dismiss), onClick = onDismiss)
                }
            }
            if (result != null) FuyaoConfirmDialog(confirming, stringResource(R.string.rime_clear_log),
                stringResource(R.string.rime_log_confirm), stringResource(R.string.clear),
                stringResource(android.R.string.cancel), {
                    confirming = false
                    if (canClear) onClear(result)
                }, { confirming = false })
            DisclosureContent(log.isNotBlank() && expanded) {
                SelectionContainer {
                    FuyaoText(
                        text = log,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                        style = AppUiTheme.textStyles.metadata.copy(fontFamily = FontFamily.Monospace)
                    )
                }
            }
        }
    }
}
