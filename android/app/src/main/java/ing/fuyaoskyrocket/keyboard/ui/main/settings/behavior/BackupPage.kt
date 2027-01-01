// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.*
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsDestination
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.formatDateTime
import ing.fuyaoskyrocket.keyboard.utils.toast
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.FuyaoTabs
import ing.fuyaoskyrocket.ui.app.rememberTabSelection
import ing.fuyaoskyrocket.ui.component.*

@Composable
internal fun InitialRestore(model: UserDataViewModel, setup: @Composable (@Composable (Boolean) -> Unit) -> Unit) {
    val state by model.state.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) {
            model.firstInstall = true
            model.inspect(it)
        }
    }
    val context = LocalContext.current
    if (state == null) setup { enabled ->
        SettingsGroup {
            SettingsAction(R.string.portable_first, enabled) {
                runCatching { picker.launch(arrayOf("*/*")) }.onFailure { context.toast(R.string.rime_backup_picker_failed) }
            }
        }
    } else BackupPage(model)
}

@Composable
internal fun BackupPage(model: UserDataViewModel, navigate: (SettingsRoute) -> Unit = {}) {
    val state by model.state.collectAsState()
    val catalog by model.catalog.collectAsState()
    val selected by model.selected.collectAsState()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) model.inspect(it)
    }
    fun picked(uri: android.net.Uri?) {
        if (uri != null) (model.state.value as? TransferState.Save)?.destination?.complete(Destination(uri, false))
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream"), ::picked)
    val saveZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip"), ::picked)
    val pager = rememberPagerState { 2 }
    val themeChoice = state as? TransferState.ThemeChoice
    val page = state.takeUnless { it is TransferState.ThemeChoice }
    var prompt by remember(page?.javaClass) { mutableIntStateOf(0) }
    val parent = LocalPageHeader.current
    fun back() {
        when (page) {
            is TransferState.Save -> prompt = R.string.backup_discard
            is TransferState.Running -> if (page.cancellable) prompt = R.string.backup_cancel_task
            is TransferState.Imported -> Unit
            null -> parent.back?.invoke()
            else -> model.dismiss()
        }
    }
    val canLeave = page is TransferState.Running && page.cancellable && !model.firstInstall
    FuyaoBackHandler(page != null && !canLeave && prompt == 0) { back() }
    val title = when (page) {
        is TransferState.Report -> R.string.backup_restore_report
        is TransferState.Options -> R.string.backup_confirm
        is TransferState.Save -> R.string.backup_save_pending
        is TransferState.Unlock -> R.string.backup_unlock
        is TransferState.Inventory, is TransferState.Review -> R.string.backup_restore
        is TransferState.Result -> if (page.saved != null) R.string.backup_finish else R.string.portable_title
        else -> R.string.portable_title
    }
    val scroll = rememberScrollState()
    val restoreScroll = rememberScrollState()
    val detailScroll = key(page?.javaClass) { rememberScrollState() }
    val viewport = if (page != null) detailScroll else if (pager.currentPage == 0) scroll else restoreScroll
    val primary: @Composable () -> Unit = {
        when (page) {
            null -> if (pager.currentPage == 0) {
                val size = catalog?.bytes(selected) ?: 0L
                val ready = catalog?.let { it.required(selected) <= it.free } == true && selected.isNotEmpty()
                Footer(R.string.next, ready, stringResource(R.string.backup_selected, selected.size, sizeLabel(size))) {
                    model.options()
                }
            } else Footer(R.string.backup_pick) {
                runCatching { picker.launch(arrayOf("*/*")) }.onFailure { context.toast(R.string.rime_backup_picker_failed) }
            }
            is TransferState.ThemeChoice -> Unit
            is TransferState.Options -> Footer(R.string.export_user_data,
                model.valid && model.password.text.contentEquals(model.repeat.text)) { model.export() }
            is TransferState.Unlock -> Footer(R.string.backup_unlock, model.valid) { model.unlock() }
            is TransferState.Inventory -> Footer(R.string.import_user_data,
                page.canRestore(model.firstInstall),
                stringResource(R.string.backup_selected, page.selected.size,
                    sizeLabel(page.selected.sumOf { page.manifest.sizes.getValue(it) }))) {
                prompt = R.string.backup_restore_confirm
            }
            is TransferState.Review -> Footer(R.string.import_user_data,
                page.selected.isNotEmpty() && (!model.firstInstall || UserDataPart.External in page.selected)) {
                prompt = R.string.backup_restore_confirm
            }
            is TransferState.Save -> Footer(R.string.save, summary = sizeLabel(page.size)) {
                runCatching { (if (page.manifest == null) saveZip else save).launch(page.filename) }.onFailure { context.toast(R.string.rime_backup_picker_failed) }
            }
            is TransferState.Report -> Footer(R.string.done) { model.dismiss() }
            is TransferState.Result -> Footer(R.string.done) { model.dismiss() }
            is TransferState.Running -> if (page.cancellable)
                Footer(android.R.string.cancel) { prompt = R.string.backup_cancel_task }
            is TransferState.Imported -> Unit
        }
    }
    val backAction = if (canLeave) parent.back else ::back
    val tabs: @Composable () -> Unit = {
        FuyaoTabs(
            titles = listOf(stringResource(R.string.backup_export), stringResource(R.string.backup_restore)),
            selected = pager.currentPage,
            onSelect = rememberTabSelection(pager),
            modifier = Modifier.pageDrag(viewport).padding(horizontal = AppUiTheme.spacing.paneOuterInset)
        )
    }
    CompositionLocalProvider(LocalPageHeader provides PageHeader(stringResource(title), backAction)) {
        SettingsScaffold(scrollState = viewport, allowSampling = false, bottomBar = primary,
            tabs = if (page == null) tabs else null) { insets ->
            if (page == null) {
                FuyaoPager(pager, onSettled = {}) { tab ->
                    FuyaoPage(state = if (tab == 0) scroll else restoreScroll, padding = insets, safe = false) {
                        Spacer(Modifier.height(6.dp))
                        if (tab == 0) ExportSelection(model, catalog, selected, navigate)
                        else FuyaoSettingsGroup(stringResource(R.string.backup_restore)) {
                            NoteText(stringResource(R.string.portable_restore))
                            NoteText(".fkb  /  " + stringResource(R.string.backup_legacy))
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }
            } else key(page.javaClass) {
                FuyaoPage(state = detailScroll, padding = insets, safe = false) {
                    TransferDetails(page, model, navigate)
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
    FuyaoDialog(show = themeChoice != null, onDismissRequest = model::dismiss,
        title = stringResource(R.string.backup_theme_zip)) {
        if (themeChoice != null) {
            Column {
                Column(Modifier.weight(1f, fill = false).heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    TransferDetails(themeChoice, model, navigate)
                }
                DialogButtons(stringResource(R.string.export), themeChoice.themes.isNotEmpty(), model::dismiss) {
                    model.exportTheme(themeChoice)
                }
            }
        }
    }
    if (prompt != 0) FuyaoConfirmDialog(true, stringResource(title), stringResource(prompt),
        stringResource(android.R.string.ok), stringResource(android.R.string.cancel), {
            val choice = prompt
            prompt = 0
            when (choice) {
                R.string.backup_restore_confirm -> model.confirm()
                R.string.backup_cancel_task -> model.cancel()
                else -> model.dismiss()
            }
        }, { prompt = 0 })
}

@Composable
private fun Footer(label: Int, enabled: Boolean = true, summary: String? = null, action: () -> Unit) {
    Box(Modifier.fillMaxWidth().background(AppUiTheme.palette.background), contentAlignment = Alignment.Center) {
        val gutter = AppUiTheme.spacing.paneOuterInset.coerceAtLeast(12.dp)
        BoxWithConstraints(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = gutter, vertical = 8.dp)) {
            val text = stringResource(label)
            if (summary == null) {
                FuyaoButton(text, action, Modifier.fillMaxWidth(), enabled)
            } else if (maxWidth < 300.dp * LocalDensity.current.fontScale) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FuyaoText(summary, Modifier.padding(horizontal = 16.dp), style = AppUiTheme.textStyles.body)
                    FuyaoButton(text, action, Modifier.fillMaxWidth(), enabled)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FuyaoText(summary, Modifier.weight(1f).padding(start = 16.dp), style = AppUiTheme.textStyles.body)
                    FuyaoButton(text, action, Modifier.widthIn(min = 104.dp), enabled)
                }
            }
        }
    }
}

@Composable
private fun ExportSelection(
    model: UserDataViewModel, catalog: BackupCatalog?, selected: Set<BackupPart>, navigate: (SettingsRoute) -> Unit
) {
    if (catalog == null) {
        if (model.scanFailed) {
            SettingsGroup {
                NoteText(stringResource(R.string.backup_scan_failed))
                SettingsAction(R.string.rime_retry) { model.refresh() }
            }
        } else PageProgress(stringResource(R.string.transfer_scan))
    } else {
        val required = catalog.required(selected)
        if (required > catalog.free) PageNote(stringResource(R.string.backup_space, sizeLabel(required), sizeLabel(catalog.free)))
        if (catalog.available.isEmpty()) PageNote(stringResource(R.string.portable_empty))
        Selection(catalog.available, selected, model::toggle, catalog)
        SettingsGroup {
            InfoRow(stringResource(R.string.backup_free), sizeLabel(catalog.free))
            SettingsAction(R.string.rime_refresh) { model.refresh() }
        }
    }
    SettingsGroup {
        SettingsAction(R.string.backup_theme_zip) { model.themes() }
        SettingsDestination(R.string.rime_backup_title, stringResource(R.string.backup_exchange)) {
            navigate(SettingsRoute.RimeBackup)
        }
        SettingsDestination(R.string.sync_page, stringResource(R.string.sync_overview)) {
            navigate(SettingsRoute.LearningTransfer)
        }
    }
}

@Composable
private fun TransferDetails(page: TransferState, model: UserDataViewModel, navigate: (SettingsRoute) -> Unit) {
    val context = LocalContext.current
    when (page) {
        is TransferState.ThemeChoice -> {
            if (page.themes.isEmpty()) PageNote(stringResource(R.string.portable_empty))
            else FuyaoSettingsGroup(stringResource(R.string.backup_theme_plain), Modifier.selectableGroup()) {
                page.themes.forEachIndexed { index, theme ->
                    FuyaoChoiceRow(theme.name, null, index == page.index,
                        onSelect = { model.state.compareAndSet(page, page.copy(index = index)) },
                        leading = { Box(Modifier.size(28.dp).background(Color(theme.keyboardColor), CircleShape)) })
                }
            }
        }
        is TransferState.Report -> {
            val result = page.summary
            if (result.attention.isNotEmpty()) FuyaoSettingsGroup(stringResource(R.string.backup_action_required)) {
                if (BackupPart.KeyCalibration in result.attention) NoteText(stringResource(R.string.learn_calibration_note))
                if (BackupPart.Npu in result.attention) SettingsDestination(R.string.backup_prepare,
                    stringResource(R.string.portable_blocked)) { navigate(SettingsRoute.VoiceModels) }
                if (BackupPart.PersonalModels in result.attention) SettingsDestination(R.string.backup_retrain,
                    stringResource(R.string.portable_retrain)) { navigate(SettingsRoute.InputModel) }
            }
            FuyaoSettingsGroup(formatDateTime(result.timestamp)) {
                for (part in result.restored) InfoRow(stringResource(part.label), stringResource(R.string.backup_restored))
                for (part in result.legacy) InfoRow(stringResource(part.label), stringResource(R.string.backup_restored))
                for (part in result.skipped) InfoRow(stringResource(part.label), stringResource(R.string.backup_skipped))
                for (part in result.legacySkipped) InfoRow(stringResource(part.label), stringResource(R.string.backup_skipped))
            }
        }
        is TransferState.Options, is TransferState.Unlock -> {
            if (page is TransferState.Options) {
                SettingsGroup {
                    NoteText(page.filename)
                    if (BackupPart.PersonalModels in page.selected) {
                        FuyaoSwitchPreference(stringResource(R.string.backup_history), model.includeHistory,
                            { model.includeHistory = it })
                    }
                    if (BackupPart.Associations in page.selected) NoteText(stringResource(R.string.learn_links_note))
                    if (BackupPart.KeyCalibration in page.selected) NoteText(stringResource(R.string.learn_calibration_note))
                    InfoRow(stringResource(R.string.backup_estimate), sizeLabel(model.catalog.value?.bytes(page.selected) ?: 0))
                }
            }
            SettingsGroup {
                if (page is TransferState.Unlock && page.failed) NoteText(stringResource(R.string.backup_failed))
                NoteText(stringResource(R.string.portable_private))
                Column(Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FuyaoPasswordField(model.password, stringResource(R.string.backup_password), Modifier.fillMaxWidth())
                    if (page is TransferState.Options) {
                        FuyaoPasswordField(model.repeat, stringResource(R.string.backup_repeat), Modifier.fillMaxWidth())
                        if (model.repeat.text.isNotEmpty() && !model.password.text.contentEquals(model.repeat.text))
                            FuyaoText(stringResource(R.string.backup_mismatch), color = AppUiTheme.errorText)
                    }
                    if (model.password.text.isNotEmpty() && !model.valid)
                        FuyaoText(stringResource(R.string.backup_password), color = AppUiTheme.errorText)
                }
                NoteText(stringResource(R.string.backup_warning))
            }
            if (page is TransferState.Options) FuyaoSettingsGroup(stringResource(R.string.backup_inspect)) {
                for (part in page.selected) InfoRow(stringResource(part.label),
                    sizeLabel(model.catalog.value?.rows?.get(part)?.bytes ?: 0))
            }
        }
        is TransferState.Inventory -> {
            SettingsGroup {
                NoteText(formatDateTime(page.manifest.timestamp) + "  /  " + page.manifest.version)
                NoteText(stringResource(R.string.portable_restore))
                if (page.needsSchemas) NoteText(stringResource(R.string.backup_requires_rime))
                if (model.firstInstall) NoteText(stringResource(R.string.portable_require))
            }
            Selection(page.manifest.sizes.keys - page.blocked, page.selected, model::toggle,
                manifest = page.manifest, blocked = page.blocked)
        }
        is TransferState.Review -> FuyaoSettingsGroup(stringResource(R.string.backup_legacy)) {
            NoteText(stringResource(R.string.transfer_choose, formatDateTime(page.preview.metadata.exportTime)))
            if (model.firstInstall) NoteText(stringResource(R.string.backup_legacy_requires_rime))
            for ((part, size) in page.preview.sizes) {
                val enabled = part in page.preview.available
                PartRow(part.label, if (enabled) sizeLabel(size) else stringResource(R.string.transfer_damaged),
                    part in page.selected, enabled) { model.toggle(part) }
            }
        }
        is TransferState.Running -> TransferStatus(page.progress)
        is TransferState.Imported -> PageNote(stringResource(R.string.user_data_imported, formatDateTime(page.timestamp)))
        is TransferState.Save -> {
            SettingsGroup {
                NoteText(page.filename)
                page.error?.let { NoteText(stringResource(it)) }
                page.written?.let { uri ->
                    SettingsAction(R.string.backup_retry_verify) { page.destination.complete(Destination(uri, true)) }
                }
            }
            page.manifest?.let { ManifestRows(it) }
        }
        is TransferState.Result -> {
            SettingsGroup {
                page.error?.let { id ->
                    page.progress.category?.let { NoteText(stringResource(it.label)) }
                    val space = page.space
                    NoteText(if (space == null) stringResource(id) else
                        stringResource(R.string.backup_space, sizeLabel(space.required), sizeLabel(space.available)))
                }
                page.saved?.let { uri ->
                    NoteText(page.name.orEmpty())
                    NoteText(stringResource(R.string.transfer_saved, sizeLabel(page.progress.bytes)))
                    SettingsAction(R.string.share) {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = if (page.manifest == null) "application/zip" else "application/octet-stream"
                            clipData = ClipData.newUri(context.contentResolver, page.name, uri)
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        runCatching { context.startActivity(Intent.createChooser(send, null)) }
                            .onFailure { context.toast(R.string.transfer_io_failed) }
                    }
                }
            }
            page.manifest?.let { ManifestRows(it) }
        }
    }
}
