/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.imePadding
import ing.fuyaoskyrocket.keyboard.data.BackupPart
import ing.fuyaoskyrocket.keyboard.data.BackupManifest
import ing.fuyaoskyrocket.keyboard.utils.iso8601UTCDateTime
import ing.fuyaoskyrocket.ui.component.FuyaoPasswordField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.TransferProgress
import ing.fuyaoskyrocket.keyboard.data.TransferProgress.Stage
import ing.fuyaoskyrocket.keyboard.data.UserDataPart
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.utils.formatDateTime
import ing.fuyaoskyrocket.keyboard.ui.compose.TransferProgressBar
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.FuyaoButton
import ing.fuyaoskyrocket.ui.component.FuyaoCheckbox
import ing.fuyaoskyrocket.ui.component.FuyaoDialog
import ing.fuyaoskyrocket.ui.component.FuyaoText
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

private val BackupPart.label get() = when (this) {
    BackupPart.Settings -> R.string.portable_settings
    BackupPart.Clipboard -> R.string.portable_clipboard
    BackupPart.Phrases -> R.string.portable_phrases
    BackupPart.Themes -> R.string.portable_themes
    BackupPart.Schemas -> R.string.portable_schemas
    BackupPart.Dictionaries -> R.string.portable_dictionaries
    BackupPart.Removed -> R.string.portable_removed
    BackupPart.TextModel -> R.string.portable_textmodel
    BackupPart.Learning -> R.string.portable_learning
    BackupPart.Vocabulary -> R.string.portable_vocabulary
    BackupPart.PersonalModels -> R.string.portable_personalmodels
    BackupPart.Speech -> R.string.portable_speech
    BackupPart.Npu -> R.string.portable_npu
    BackupPart.Font -> R.string.portable_font
    BackupPart.Emoji -> R.string.portable_emoji
}

internal val BackupPart.exportLabel get() = when (this) {
    BackupPart.TextModel -> R.string.portable_export_textmodel
    BackupPart.Learning -> R.string.portable_export_learning
    BackupPart.Vocabulary -> R.string.portable_export_vocabulary
    BackupPart.PersonalModels -> R.string.portable_export_personalmodels
    BackupPart.Speech -> R.string.portable_export_speech
    BackupPart.Npu -> R.string.portable_export_npu
    else -> R.string.export_user_data
}

@Composable
private fun Parts(
    manifest: BackupManifest?, selected: Set<BackupPart>, blocked: Set<BackupPart> = emptySet(),
    toggle: ((BackupPart) -> Unit)? = null
) {
    for (part in BackupPart.entries) {
        val size = manifest?.sizes?.get(part)
        val enabled = toggle != null && part !in blocked && (manifest == null || size != null)
        val checked = part in selected
        val row = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        Row(if (enabled) row.toggleable(checked, role = Role.Checkbox) { toggle(part) } else row,
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (toggle != null) FuyaoCheckbox(checked, null, enabled = enabled)
            Column(Modifier.weight(1f)) {
                FuyaoText(stringResource(part.label))
                if (manifest != null) {
                    val note = when {
                        part !in manifest.selected -> stringResource(R.string.portable_skip)
                        part in blocked -> stringResource(R.string.portable_blocked)
                        size != null -> stringResource(R.string.portable_detail, manifest.counts.getValue(part),
                            Formatter.formatShortFileSize(LocalContext.current, size))
                        part == BackupPart.Npu -> stringResource(if (manifest.bundledNpu) R.string.portable_builtin
                            else R.string.portable_npu_missing)
                        else -> stringResource(R.string.portable_missing)
                    }
                    FuyaoText(note, style = AppUiTheme.textStyles.metadata,
                        color = if (part in blocked) AppUiTheme.errorText else AppUiTheme.palette.muted)
                }
            }
        }
    }
}

private val UserDataPart.label get() = when (this) {
    UserDataPart.Settings -> R.string.transfer_settings
    UserDataPart.Databases -> R.string.transfer_databases
    UserDataPart.External -> R.string.transfer_external
    UserDataPart.Recent -> R.string.transfer_recent
}

@Composable
internal fun UserDataDialog(state: TransferState?, model: UserDataViewModel) {
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        (model.state.value as? TransferState.Save)?.destination?.complete(it)
    }
    val progress = when (state) {
        is TransferState.Running -> state.progress
        is TransferState.Result -> state.progress
        else -> null
    }
    val exporting = state is TransferState.Options || state is TransferState.Save || when (progress?.stage) {
        Stage.Sync, Stage.Scan, Stage.Pack, Stage.Save -> true
        else -> false
    }
    androidx.compose.runtime.key(state?.javaClass) {
        TransferDialog(state, model, exporting) { save.launch(it) }
    }
}

@Composable
private fun TransferDialog(
    state: TransferState?, model: UserDataViewModel,
    exporting: Boolean, launch: (String) -> Unit
) {
    FuyaoDialog(
        show = state != null, onDismissRequest = model::dismiss,
        title = stringResource(if (exporting) R.string.export_user_data else R.string.import_user_data)
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().scrollEndHaptic().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (state) {
                is TransferState.Options, is TransferState.Unlock -> {
                    if (state is TransferState.Options) {
                        FuyaoText(stringResource(R.string.portable_choose))
                        Parts(null, state.selected, toggle = model::toggle)
                    }
                    FuyaoText(stringResource(R.string.portable_private))
                    FuyaoPasswordField(model.password, stringResource(R.string.backup_password), Modifier.fillMaxWidth())
                    if (state is TransferState.Options) {
                        FuyaoPasswordField(model.repeat, stringResource(R.string.backup_repeat), Modifier.fillMaxWidth())
                        FuyaoText(stringResource(R.string.backup_warning))
                        DialogButtons(stringResource(R.string.export), state.selected.isNotEmpty() && model.valid &&
                            model.password.text.contentEquals(model.repeat.text), model::dismiss, accept = model::export)
                    } else DialogButtons(stringResource(android.R.string.ok), model.valid, model::dismiss, accept = model::unlock)
                }
                is TransferState.Save -> {
                    Parts(state.manifest, state.manifest.sizes.keys)
                    DialogButtons(stringResource(R.string.save), true, model::dismiss) {
                        launch("FuyaoKeyboard_" + iso8601UTCDateTime(state.manifest.timestamp) + ".fkb")
                    }
                }
                is TransferState.Inventory -> {
                    FuyaoText(formatDateTime(state.manifest.timestamp) + "  /  " + state.manifest.version)
                    FuyaoText(stringResource(R.string.portable_restore))
                    Parts(state.manifest, state.selected, state.blocked, model::toggle)
                    val missing = model.firstInstall && BackupPart.Schemas !in state.selected
                    if (missing) FuyaoText(stringResource(R.string.portable_require), color = AppUiTheme.errorText)
                    DialogButtons(stringResource(R.string.import_), !missing && state.selected.isNotEmpty(),
                        model::dismiss, destructive = true, accept = model::confirm)
                }
                is TransferState.Review -> {
                    val preview = state.preview
                    FuyaoText(stringResource(R.string.transfer_choose, formatDateTime(preview.metadata.exportTime)))
                    for ((part, size) in preview.sizes) {
                        val enabled = part in preview.available
                        val checked = part in state.selected
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .toggleable(checked, enabled, Role.Checkbox) { model.toggle(part) },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            FuyaoCheckbox(checked, null, enabled = enabled)
                            Column(Modifier.weight(1f)) {
                                FuyaoText(stringResource(part.label))
                                if (enabled) FuyaoText(Formatter.formatShortFileSize(LocalContext.current, size),
                                    style = AppUiTheme.textStyles.metadata, color = AppUiTheme.palette.muted)
                                else FuyaoText(stringResource(R.string.transfer_damaged), color = AppUiTheme.errorText)
                            }
                        }
                    }
                    DialogButtons(stringResource(R.string.import_), state.selected.isNotEmpty(),
                        model::dismiss, destructive = true, accept = model::confirm)
                }
                is TransferState.Running -> TransferStatus(state.progress)
                is TransferState.Imported -> FuyaoText(
                    stringResource(R.string.user_data_imported, formatDateTime(state.timestamp))
                )
                is TransferState.Result -> {
                    if (state.error != null) {
                        TransferStatus(state.progress, failed = true)
                        FuyaoText(stringResource(state.error), color = AppUiTheme.errorText)
                    } else {
                        FuyaoText(stringResource(R.string.transfer_saved,
                            Formatter.formatShortFileSize(LocalContext.current, state.progress.bytes)))
                    }
                    state.manifest?.let { Parts(it, it.sizes.keys) }
                    FuyaoButton(stringResource(android.R.string.ok), model::dismiss, Modifier.fillMaxWidth())
                }
                null -> Unit
            }
        }
    }
}

@Composable
private fun TransferStatus(progress: TransferProgress, failed: Boolean = false) {
    val (step, label) = when (progress.stage) {
        Stage.Sync -> 1 to R.string.transfer_sync
        Stage.Scan -> 2 to R.string.transfer_scan
        Stage.Pack -> 3 to R.string.transfer_pack
        Stage.Save -> 4 to R.string.transfer_save
        Stage.Read -> 1 to R.string.transfer_read
        Stage.Check -> 2 to R.string.transfer_check
        Stage.Stop -> 3 to R.string.transfer_stop
        Stage.Restore -> 4 to R.string.transfer_restore
    }
    FuyaoText("$step/4  ${stringResource(label)}", style = AppUiTheme.textStyles.itemTitle)
    progress.part?.let { FuyaoText(stringResource(it.label)) }
    if (failed) return
    val context = LocalContext.current
    val bar = Modifier.fillMaxWidth().height(8.dp)
    val done = Formatter.formatShortFileSize(context, progress.bytes)
    if (progress.total <= 0 || progress.bytes > progress.total) {
        TransferProgressBar(null, bar)
        if (progress.bytes > 0) FuyaoText(done)
    } else {
        val fraction = (progress.bytes.toDouble() / progress.total).toFloat()
        TransferProgressBar(fraction, bar)
        val percent = progress.bytes * 100 / progress.total
        FuyaoText("$percent%    $done / ${Formatter.formatShortFileSize(context, progress.total)}")
    }
}
