/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.update.ui

import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.profiles.DictionaryImport
import ing.fuyaoskyrocket.keyboard.profiles.DictionarySourcePicker
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsActionRow
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.rime.update.ReleaseSourceConfig
import ing.fuyaoskyrocket.keyboard.rime.update.UpdateState
import ing.fuyaoskyrocket.keyboard.rime.update.isValidProxyPrefix
import ing.fuyaoskyrocket.keyboard.rime.update.ui.UpdateViewModel.SourceErrors
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.InfoRow
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.settingsScroll
import kotlinx.coroutines.flow.drop
import ing.fuyaoskyrocket.keyboard.ui.compose.TransferProgressBar
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.WanxiangInfo
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.wanxiangState

/**
 * The Updates screen: the sources, the proxy prefix, the versions of the selected source and the
 * actions.
 */
@Composable
fun UpdateScreen(viewModel: UpdateViewModel) {
    var useWanxiang by rememberDraftWanxiang()
    val wanxiang = wanxiangState()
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
    val keyboardEdition by viewModel.newKeyboardEdition.collectAsStateWithLifecycle()

    val inProgress = state.isInProgress
    // the outcome of a check only tells about the source it was made for
    val resultIsForSelected = resultSourceId == selectedId
    val upToDate = resultIsForSelected && state is UpdateState.UpToDate
    val updateAvailable = resultIsForSelected && state is UpdateState.UpdateAvailable
    val installed = selectedId?.let { localVersions?.get(it) }
    val selected = sources.firstOrNull { it.id == selectedId }
    val proxyTrimmed = proxyPrefix.trim()
    val proxyInvalid = proxyTrimmed.isNotEmpty() && !isValidProxyPrefix(proxyTrimmed)

    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val exits = rememberDeleteEffects(sources.map { it.id })
    val target = sources.firstOrNull { it.id == removing }
    var replacing by rememberSaveable(selectedId) { mutableStateOf<String?>(null) }
    val action = stringResource(if (upToDate) R.string.rime_reinstall_full_package else R.string.rime_update)
    val canInstall = !inProgress && !proxyInvalid && selected != null &&
        (updateAvailable || upToDate || (localVersions != null && installed == null))

    val scroll = rememberScrollState()
    FuyaoScreen(scrollState = scroll) { insets ->
        Column(Modifier.fillMaxSize().settingsScroll().deleteViewport(exits)
            .verticalScroll(scroll, overscrollEffect = null).padding(insets)) {
            selected?.let { SectionHeader(it.title) }
            if (selected != null) SettingsGroup {
                if (selected.isFuyao) {
                    EditionChoice(selected.keyboardEdition, !inProgress, viewModel::selectEdition)
                }
                val alternateVersion = if (selected.isFuyao) {
                    localVersions?.get(selected.copy(keyboardEdition = !selected.keyboardEdition).id)
                } else null
                val installedText = when {
                    localVersions == null -> stringResource(R.string.rime_loading)
                    installed != null -> installed.toString()
                    alternateVersion != null -> stringResource(
                        if (selected.keyboardEdition) R.string.rime_package_standard else R.string.rime_package_keyboard
                    ) + " " + alternateVersion
                    else -> stringResource(R.string.rime_not_installed)
                }
                InfoRow(
                    label = stringResource(R.string.rime_installed_version),
                    value = installedText,
                    monospace = true
                )
                if (selected.isFuyao && wanxiang?.local != true) WanxiangInfo(wanxiang)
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
                        value = version + "\n" + stringResource(text),
                        monospace = true
                    )
                }
                UpdateProgress(state, failureTitle)
                SettingsActionRow {
                    FuyaoTonalButton(stringResource(R.string.rime_check), onClick = viewModel::check,
                        enabled = !inProgress && !proxyInvalid, modifier = Modifier.weight(1f))
                    FuyaoButton(action, onClick = { replacing = selectedId }, enabled = canInstall,
                        modifier = Modifier.weight(1f))
                }
                if (state.canCancel) SettingsAction(R.string.rime_cancel, onClick = viewModel::cancel)
            }
            SectionHeader(stringResource(R.string.rime_update_sources))
            SettingsGroup {
                sources.forEach { source ->
                    Row(Modifier.fillMaxWidth().deleteRow(exits, source.id).FuyaoSettingsSurface(), verticalAlignment = Alignment.CenterVertically) {
                        FuyaoPreference(
                            title = source.title, modifier = Modifier.weight(1f),
                            summary = if (source.isFuyao) source.repository
                                else source.repository + "\n" + source.assetPattern,
                            leading = { FuyaoRadioButton(source.id == selectedId, null, enabled = !inProgress) },
                            onClick = if (inProgress) null else ({ viewModel.selectSource(source.id) })
                        )
                        FuyaoIconButton(onClick = { removing = source.id }, enabled = !inProgress) {
                            FuyaoIcon(ImageVector.vectorResource(R.drawable.ic_ms_delete),
                                stringResource(R.string.rime_remove_source, source.title),
                                tint = AppUiTheme.errorText)
                        }
                    }
                }
                SettingsAction(R.string.rime_add_source, enabled = !inProgress, onClick = viewModel::showAddSource)
            }
            SectionHeader(stringResource(R.string.rime_proxy_prefix))
            SettingsGroup {
                Column(Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(12.dp)) {
                    SourceField(proxyPrefix, viewModel::setProxyPrefix, R.string.rime_proxy_prefix_placeholder,
                        KeyboardType.Uri)
                    if (proxyInvalid) FuyaoText(stringResource(R.string.rime_proxy_prefix_invalid),
                        color = AppUiTheme.errorText)
                }
            }
            SectionHeader(stringResource(R.string.rime_local_import))
            SettingsGroup {
                if (selected == null) {
                    UpdateProgress(state, failureTitle)
                    if (state.canCancel) SettingsAction(R.string.rime_cancel, onClick = viewModel::cancel)
                }
                if (wanxiang?.local == true && wanxiang.canToggle) {
                    val edition = stringResource(if (wanxiang.keyboardEdition) R.string.rime_package_keyboard
                        else R.string.rime_package_standard)
                    InfoRow(stringResource(R.string.rime_installed_version),
                        listOfNotNull(edition, wanxiang.releaseVersion).joinToString("  "))
                    WanxiangInfo(wanxiang)
                }
                LocalPackageImport(viewModel, !inProgress)
            }
            LocalModelImport(enabled = !inProgress)
        }
    }
    FuyaoDialog(show = target != null, title = stringResource(R.string.rime_remove_source, target?.title.orEmpty()),
        summary = stringResource(R.string.rime_remove_confirm), onDismissRequest = { removing = null }) {
        DialogButtons(stringResource(R.string.rime_remove_action), !inProgress, { removing = null }, destructive = true) {
            target?.let {
                exits.capture(it.id)
                viewModel.removeSource(it.id)
            }
            removing = null
        }
    }
    FuyaoDialog(show = replacing == selectedId && selected != null, title = selected?.title,
        onDismissRequest = { replacing = null }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (selected?.isFuyao == true && replacing != null && !proxyInvalid) {
                DownloadSizes(selected.keyboardEdition, proxyPrefix, installed.takeUnless { upToDate })
                InstallChoices(useWanxiang, selected.keyboardEdition, canInstall) { useWanxiang = it }
            }
            NoteText(stringResource(R.string.rime_replace_warning))
            DialogButtons(action, canInstall, { replacing = null }, destructive = true) {
                replacing = null
                viewModel.install(useWanxiang, reinstall = upToDate)
            }
        }
    }
    AddSourceDialog(
        show = addingSource,
        keyboardEdition = keyboardEdition,
        onEditionChange = { viewModel.newKeyboardEdition.value = it },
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

/** The job that is running, or the result of the last one. */
@Composable
internal fun UpdateProgress(state: UpdateState, failureTitle: Int?) {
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
    Column(modifier = Modifier.fillMaxWidth().FuyaoSettingsSurface()) {
        TransferProgressBar(progress)
        FuyaoText(
            text = text,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = AppUiTheme.textStyles.body
        )
    }
}

/** How a job ended. A failure shows its message, and its stack on demand. */
@Composable
private fun ResultRow(title: String, isError: Boolean, message: String?, details: String?) {
    var showDetails by rememberSaveable(details) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth().FuyaoSettingsSurface()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        FuyaoText(
            text = title,
            style = AppUiTheme.textStyles.itemTitle,
            color = if (isError) AppUiTheme.errorText else AppUiTheme.palette.foreground
        )
        if (message != null) {
            FuyaoText(
                text = message,
                modifier = Modifier.padding(top = 4.dp),
                style = AppUiTheme.textStyles.body,
                color = AppUiTheme.palette.muted
            )
        }
        if (details != null) {
            FuyaoTextButton(stringResource(if (showDetails) R.string.rime_hide_details else R.string.rime_details),
                onClick = { showDetails = !showDetails }, modifier = Modifier.padding(top = 4.dp))
            DisclosureContent(showDetails) {
                SelectionContainer {
                    FuyaoText(
                        text = details,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState()),
                        style = AppUiTheme.textStyles.metadata.copy(fontFamily = FontFamily.Monospace)
                    )
                }
            }
        }
    }
}

@Composable
private fun AddSourceDialog(
    show: Boolean,
    name: String,
    repository: String,
    assetPattern: String,
    errors: SourceErrors,
    keyboardEdition: Boolean,
    onEditionChange: (Boolean) -> Unit,
    onNameChange: (String) -> Unit,
    onRepositoryChange: (String) -> Unit,
    onAssetPatternChange: (String) -> Unit,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
) {
    FuyaoDialog(show = show, onDismissRequest = onDismiss, title = stringResource(R.string.rime_add_source)) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SourceField(name, onNameChange, R.string.rime_source_display_name)
            RepositoryFields(repository, assetPattern, errors, onRepositoryChange, onAssetPatternChange,
                keyboardEdition, onEditionChange)
            if (errors.exists) FuyaoText(stringResource(R.string.rime_source_exists), color = AppUiTheme.errorText)
            DialogButtons(stringResource(R.string.rime_add), true, onDismiss, accept = onAdd)
        }
    }
}

@Composable
private fun EditionChoice(keyboard: Boolean, enabled: Boolean, select: (Boolean) -> Unit) {
    FuyaoChoicePreference(
        title = stringResource(R.string.rime_package_edition),
        items = listOf(stringResource(R.string.rime_package_keyboard), stringResource(R.string.rime_package_standard)),
        selectedIndex = if (keyboard) 0 else 1,
        enabled = enabled,
        onSelectedIndexChange = { select(it == 0) },
    )
}

@Composable
private fun RepositoryFields(
    repository: String,
    assetPattern: String,
    errors: SourceErrors,
    onRepositoryChange: (String) -> Unit,
    onAssetPatternChange: (String) -> Unit,
    keyboardEdition: Boolean,
    onEditionChange: (Boolean) -> Unit,
) {
    val normalized = ReleaseSourceConfig.repositoryOf(repository)
    val invalid = errors.repository && normalized == null
    SourceField(repository, onRepositoryChange, R.string.rime_source_repository, KeyboardType.Uri)
    FuyaoText(stringResource(if (invalid) R.string.rime_source_repo_invalid else R.string.rime_source_repo_hint),
        color = if (invalid) AppUiTheme.errorText else AppUiTheme.palette.muted)
    if (normalized == ReleaseSourceConfig.FUYAO_REPOSITORY) {
        EditionChoice(keyboardEdition, true, onEditionChange)
    } else if (normalized != null) {
        SourceField(assetPattern, onAssetPatternChange, R.string.rime_source_asset_pattern, KeyboardType.Ascii)
        val badPattern = errors.assetPattern && !ReleaseSourceConfig.acceptsPattern(assetPattern.trim())
        FuyaoText(stringResource(if (badPattern) R.string.rime_source_asset_invalid else R.string.rime_source_date_tags),
            color = if (badPattern) AppUiTheme.errorText else AppUiTheme.palette.muted)
    }
}

@Composable
fun FirstInstallScreen(viewModel: UpdateViewModel, restore: @Composable (Boolean) -> Unit, preferences: @Composable () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val repository by viewModel.newSourceRepository.collectAsStateWithLifecycle()
    val assetPattern by viewModel.newSourceAssetPattern.collectAsStateWithLifecycle()
    val errors by viewModel.sourceErrors.collectAsStateWithLifecycle()
    val keyboardEdition by viewModel.newKeyboardEdition.collectAsStateWithLifecycle()
    val proxy by viewModel.proxyPrefix.collectAsStateWithLifecycle()
    val invalidProxy = proxy.isNotBlank() && !isValidProxyPrefix(proxy.trim())
    val dictionary = androidx.lifecycle.viewmodel.compose.viewModel<DictionaryImport>()
    val action = stringResource(R.string.rime_download_install)
    val fuyao = ReleaseSourceConfig.repositoryOf(repository) == ReleaseSourceConfig.FUYAO_REPOSITORY
    var online by rememberSaveable { mutableStateOf(false) }
    var useWanxiang by rememberDraftWanxiang()
    var confirm by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = online && !confirm && !state.isInProgress) { online = false }

    val scroll = rememberScrollState()
    FuyaoScreen(scrollState = scroll) { insets ->
        Column(Modifier.fillMaxSize().settingsScroll()
            .verticalScroll(scroll, overscrollEffect = null).padding(insets)) {
            val free = !state.isInProgress && !dictionary.busy
            if (!online) {
                DictionarySourcePicker(dictionary, enabled = !state.isInProgress) {
                    FuyaoSettingsGroup(stringResource(R.string.rime_title)) {
                        SettingsAction(R.string.input_download_fuyao, free) {
                            if (repository.isBlank()) viewModel.newSourceRepository.value = "fuyaorime"
                            online = true
                        }
                        LocalPackageImport(viewModel, free)
                    }
                }
                restore(free)
            }
            if (online && free) FuyaoSettingsGroup(stringResource(R.string.rime_update_sources)) {
                Column(Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    RepositoryFields(repository, assetPattern, errors,
                        { viewModel.newSourceRepository.value = it }, { viewModel.newSourceAssetPattern.value = it },
                        keyboardEdition, { viewModel.newKeyboardEdition.value = it })
                    SourceField(proxy, viewModel::setProxyPrefix, R.string.rime_setup_proxy, KeyboardType.Uri)
                    if (invalidProxy) FuyaoText(stringResource(R.string.rime_proxy_prefix_invalid),
                        color = AppUiTheme.errorText)
                }
                if (fuyao) InstallChoices(useWanxiang, keyboardEdition, free) { useWanxiang = it }
                SettingsActionRow {
                    FuyaoTonalButton(stringResource(android.R.string.cancel), onClick = { online = false },
                        modifier = Modifier.weight(1f))
                    FuyaoButton(action, onClick = { confirm = viewModel.validateSource() },
                        enabled = repository.isNotBlank() && !invalidProxy, modifier = Modifier.weight(1f))
                }
            }
            if (state !is UpdateState.Idle) SettingsGroup {
                if (state is UpdateState.LocalNewer) {
                    InfoRow(stringResource(R.string.rime_installed_version), stringResource(R.string.rime_local_newer))
                } else UpdateProgress(state, R.string.rime_update_failed)
                if (state.canCancel) SettingsAction(R.string.rime_cancel, onClick = viewModel::cancel)
            }
            LocalModelImport(enabled = free)
            preferences()
            Spacer(Modifier.height(12.dp))
        }
    }
    FuyaoDialog(show = confirm, title = ReleaseSourceConfig.repositoryOf(repository) ?: action,
        onDismissRequest = { confirm = false }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (confirm && fuyao && !invalidProxy) DownloadSizes(keyboardEdition, proxy)
            NoteText(stringResource(R.string.rime_replace_warning))
            DialogButtons(action, !state.isInProgress && !invalidProxy, { confirm = false }) {
                confirm = false
                if (viewModel.validateSource()) viewModel.installFirstPackage(useWanxiang)
            }
        }
    }
}

@Composable
private fun SourceField(value: String, change: (String) -> Unit, label: Int, type: KeyboardType = KeyboardType.Text) {
    val state = androidx.compose.runtime.remember { androidx.compose.foundation.text.input.TextFieldState(value) }
    val update by rememberUpdatedState(change)
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.drop(1).collect { update(it) }
    }
    FuyaoTextField(state = state, label = stringResource(label), useLabelAsPlaceholder = true,
        modifier = Modifier.fillMaxWidth(), lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(keyboardType = type))
}
