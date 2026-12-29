// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.rime.update.ui

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.lm.TextModels
import ing.fuyaoskyrocket.keyboard.ui.compose.InfoRow
import ing.fuyaoskyrocket.keyboard.ui.compose.PageNote
import ing.fuyaoskyrocket.keyboard.ui.compose.PageProgress
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.InputModelTools
import ing.fuyaoskyrocket.keyboard.utils.toast

/** The prediction model has its own verifier and rollback slot, independent of the Rime ZIP. */
@Composable
internal fun LocalModelImport(enabled: Boolean) {
    val context = LocalContext.current
    val tools = viewModel<InputModelTools>()
    val status by TextModels.status.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && enabled) tools.run { TextModels.importFrom(uri, tree = false) }
    }
    SectionHeader(stringResource(R.string.lm_setup_optional))
    SettingsGroup {
        val value = status.details?.let {
            "${it.sizeName} (${it.format})  ${Formatter.formatFileSize(context, it.bytes)}  ${it.sha256.take(12)}"
        }
        InfoRow(stringResource(R.string.lm_files), value ?: stringResource(R.string.lm_absent))
        SettingsAction(R.string.lm_zip, enabled && tools.free) {
            runCatching { picker.launch(arrayOf("application/zip", "application/octet-stream")) }
                .onFailure { context.toast(R.string.rime_backup_picker_failed) }
        }
    }
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    if (tools.message != 0) {
        if (tools.free) PageNote(stringResource(tools.message), live)
        else PageProgress(stringResource(tools.message), live)
    } else if (status.failed) {
        PageNote(stringResource(R.string.lm_failed), live)
    }
}
