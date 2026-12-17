/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.text.format.Formatter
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
import ing.fuyaoskyrocket.ui.AppControlFamily
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.FuyaoButton
import ing.fuyaoskyrocket.ui.component.FuyaoCheckbox
import ing.fuyaoskyrocket.ui.component.FuyaoDialog
import ing.fuyaoskyrocket.ui.component.FuyaoLinearProgress
import ing.fuyaoskyrocket.ui.component.FuyaoText
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

private val UserDataPart.label get() = when (this) {
    UserDataPart.Settings -> R.string.transfer_settings
    UserDataPart.Databases -> R.string.transfer_databases
    UserDataPart.External -> R.string.transfer_external
    UserDataPart.Recent -> R.string.transfer_recent
}

@Composable
internal fun UserDataDialog(state: TransferState?, model: UserDataViewModel) {
    val progress = when (state) {
        is TransferState.Running -> state.progress
        is TransferState.Result -> state.progress
        else -> null
    }
    val exporting = when (progress?.stage) {
        Stage.Sync, Stage.Scan, Stage.Pack, Stage.Save -> true
        else -> false
    }
    FuyaoDialog(
        show = state != null, onDismissRequest = model::dismiss,
        title = stringResource(if (exporting) R.string.export_user_data else R.string.import_user_data)
    ) {
        Column(
            Modifier.fillMaxWidth().scrollEndHaptic().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (state) {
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
        FuyaoLinearProgress(bar)
        if (progress.bytes > 0) FuyaoText(done)
    } else {
        val fraction = (progress.bytes.toDouble() / progress.total).toFloat()
        if (AppUiTheme.policy.controls == AppControlFamily.Miuix) {
            top.yukonga.miuix.kmp.basic.LinearProgressIndicator(progress = { fraction }, modifier = bar)
        } else {
            androidx.compose.material3.LinearProgressIndicator(progress = { fraction }, modifier = bar,
                color = AppUiTheme.palette.accent, trackColor = AppUiTheme.palette.divider)
        }
        val percent = progress.bytes * 100 / progress.total
        FuyaoText("$percent%    $done / ${Formatter.formatShortFileSize(context, progress.total)}")
    }
}
