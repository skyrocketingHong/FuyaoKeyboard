// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.lm.*
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.rime.update.*
import ing.fuyaoskyrocket.keyboard.rime.update.ui.UpdateProgress
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.utils.toast
import ing.fuyaoskyrocket.ui.component.*

/** The current deployed state is independent of the preferred mode and cached model files. */
@Composable
internal fun wanxiangState(): WanxiangStatus? {
    val update by RimeUpdateService.manager.state.collectAsStateWithLifecycle()
    val schemas by RimeRepository.schemas.collectAsStateWithLifecycle()
    val busy by RimeRepository.busy.collectAsStateWithLifecycle()
    val idle = !busy && !update.isInProgress
    return key(idle, schemas, update is UpdateState.Success) {
        val status by produceState<WanxiangStatus?>(null) {
            if (idle) value = RimeUpdateService.wanxiangStatus()
        }
        status
    }
}

@Composable
internal fun WanxiangInfo(status: WanxiangStatus?) {
    val label = stringResource(R.string.wanxiang_model)
    if (status == null) {
        InfoRow(label, stringResource(R.string.rime_loading))
        return
    }
    if (!status.canToggle) {
        InfoRow(label, stringResource(R.string.wanxiang_unmanaged))
        return
    }
    val state = when {
        !status.installed -> R.string.rime_not_installed
        !status.enabled -> R.string.disabled
        !status.compatible -> R.string.wanxiang_inactive
        else -> R.string.enabled
    }
    val version = if (status.installed) status.installedVersion ?: status.version else status.version
    val size = status.bytes.takeIf { it > 0 }?.let { Formatter.formatFileSize(LocalContext.current, it) }
    InfoRow(label, listOfNotNull(stringResource(state), version, size).joinToString("  "))
}

@Composable
internal fun InputModeChoice(mode: InputMode, enabled: Boolean, change: (InputMode) -> Unit) {
    FuyaoChoicePreference(
        title = stringResource(R.string.input_mode_choice),
        items = InputModel.entries.map { stringResource(it.stringRes) },
        selectedIndex = mode.model.ordinal,
        enabled = enabled,
        onSelectedIndexChange = { change(mode.copy(model = InputModel.entries[it])) }
    )
    NoteText(stringResource(mode.model.description))
}

@Composable
internal fun InputModes(active: InputMode, ready: Boolean) {
    val status = wanxiangState()
    val update by RimeUpdateService.manager.state.collectAsStateWithLifecycle()
    val free = ready && status != null
    val local by TextModels.status.collectAsStateWithLifecycle()
    val running by ModelPolicy.active.collectAsStateWithLifecycle()
    val access by lastModelAccess.collectAsStateWithLifecycle()
    var pending by rememberSaveable { mutableStateOf<InputModel?>(null) }
    var selecting by rememberSaveable { mutableStateOf<InputModel?>(null) }
    var changing by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    var chosenZip by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    val archive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        chosenZip = uri
        if (uri == null) selecting = null
    }
    LaunchedEffect(chosenZip, free) {
        val uri = chosenZip ?: return@LaunchedEffect
        val model = selecting ?: return@LaunchedEffect
        if (!free || status == null) return@LaunchedEffect
        chosenZip = null
        selecting = null
        if (status.canDownload && status.canToggle) {
            changing = true
            active.copy(model = model).withWanxiang(true).applyMode(status, uri)
        } else context.toast(R.string.rime_operation_failed)
    }
    fun choose(next: InputMode) {
        if (status == null || !free) return
        if (next.changeNeeded(status) == ModeChange.ModelRequired) {
            pending = next.model
        } else {
            changing = next.changeNeeded(status) == ModeChange.Redeploy
            next.applyMode(status)
        }
    }
    SettingsGroup {
        InputModeChoice(active, free) { next ->
            if (status != null) choose(next.forInstalled(status))
        }
        if (active.model == InputModel.Traditional && status?.canToggle == true) {
            FuyaoSwitchPreference(stringResource(R.string.wanxiang_enable), active.wanxiang,
                { choose(active.withWanxiang(it)) }, enabled = free)
        }
        WanxiangInfo(status)
        if (status != null && active.changeNeeded(status) != ModeChange.Preference) {
            SettingsAction(if (active.wanxiang) R.string.wanxiang_enable else R.string.wanxiang_disable, free) {
                choose(active)
            }
        }
        val localState = when {
            !active.model.local -> R.string.disabled
            local.failed -> R.string.lm_failed
            local.details == null -> R.string.lm_absent
            !TextModels.matchesLanguage(local.details) -> R.string.lm_bind_hans
            running -> R.string.enabled
            access == ModelAccess.Blocked -> R.string.lm_private_field
            else -> R.string.input_waiting
        }
        InfoRow("FuyaoKeyboardLM", stringResource(localState))
        if (changing && (update.isInProgress || update is UpdateState.Failed)) {
            UpdateProgress(update, R.string.rime_update_failed)
            if (update.canCancel) SettingsAction(R.string.rime_cancel) { RimeUpdateService.manager.cancel() }
        }
    }
    FuyaoDialog(show = pending != null, title = stringResource(R.string.wanxiang_model),
        onDismissRequest = { pending = null }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            NoteText(stringResource(R.string.wanxiang_required))
            WanxiangInfo(status)
            if (status?.canDownload == true) {
                SettingsAction(R.string.wanxiang_download, free) {
                    val selected = pending ?: return@SettingsAction
                    pending = null
                    changing = true
                    active.copy(model = selected).withWanxiang(true).applyMode(status)
                }
                SettingsAction(R.string.wanxiang_zip, free) {
                    selecting = pending
                    pending = null
                    runCatching { archive.launch(arrayOf("application/zip", "application/octet-stream")) }
                        .onFailure { context.toast(R.string.rime_backup_picker_failed) }
                }
            } else NoteText(stringResource(R.string.rime_reinstall_full_package))
            SettingsAction(android.R.string.cancel) { pending = null }
        }
    }
}
