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
import ing.fuyaoskyrocket.keyboard.profiles.Profiles
import ing.fuyaoskyrocket.keyboard.profiles.profileSnapshot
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
internal fun ProfileModelStatus(ready: Boolean) {
    profileSnapshot()
    val profile = Profiles.current()
    val local by TextModels.status.collectAsStateWithLifecycle()
    val running by ModelPolicy.active.collectAsStateWithLifecycle()
    val access by lastModelAccess.collectAsStateWithLifecycle()
    SettingsGroup {
        NoteText(stringResource(R.string.profiles_model_note))
        if (profile != null) {
            InfoRow(stringResource(R.string.profiles_current), profile.name)
            val localState = when {
                !profile.model || profile.language != "zh-Hans" || !(profile.rank || profile.predict) -> R.string.disabled
                local.failed -> R.string.profiles_model_failed
                local.details == null -> R.string.lm_absent
                !TextModels.matchesLanguage(local.details) -> R.string.lm_bind_hans
                running -> R.string.enabled
                access == ModelAccess.Blocked -> R.string.lm_private_field
                else -> R.string.input_waiting
            }
            InfoRow("FuyaoKeyboardLM", stringResource(localState))
        }
    }
    if (profile?.native == false) WanxiangControls(ready)
}

@Composable
internal fun WanxiangControls(ready: Boolean) {
    val status = wanxiangState()
    val update by RimeUpdateService.manager.state.collectAsStateWithLifecycle()
    val free = ready && status?.canToggle == true
    var pending by rememberSaveable { mutableStateOf(false) }
    var changing by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    var chosenZip by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    val archive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { chosenZip = it }
    fun change(enabled: Boolean, zip: android.net.Uri? = null) {
        if (!free || update.isInProgress) return
        changing = true
        RimeUpdateService.setWanxiang(enabled, zip) {
            AppPrefs.getInstance().keyboard.traditionalWanxiang.setValue(enabled)
        }
    }
    LaunchedEffect(chosenZip, free) {
        val uri = chosenZip ?: return@LaunchedEffect
        if (!ready || status == null) return@LaunchedEffect
        chosenZip = null
        if (status.canDownload && free) change(true, uri)
        else context.toast(R.string.rime_operation_failed)
    }
    if (status?.canToggle == true || changing) SettingsGroup {
        if (status?.canToggle == true) {
            FuyaoSwitchPreference(stringResource(R.string.wanxiang_enable), status.enabled,
                { if (it && !status.installed) pending = true else change(it) }, enabled = free)
            WanxiangInfo(status)
        }
        if (changing && (update.isInProgress || update is UpdateState.Failed)) {
            UpdateProgress(update, R.string.rime_update_failed)
            if (update.canCancel) SettingsAction(R.string.rime_cancel) { RimeUpdateService.manager.cancel() }
        }
    }
    FuyaoDialog(show = pending, title = stringResource(R.string.wanxiang_model),
        onDismissRequest = { pending = false }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            NoteText(stringResource(R.string.wanxiang_required))
            WanxiangInfo(status)
            if (status?.canDownload == true) {
                SettingsAction(R.string.wanxiang_download, free) {
                    pending = false
                    change(true)
                }
                SettingsAction(R.string.wanxiang_zip, free) {
                    pending = false
                    runCatching { archive.launch(arrayOf("application/zip", "application/octet-stream")) }
                        .onFailure { context.toast(R.string.rime_backup_picker_failed) }
                }
            } else NoteText(stringResource(R.string.rime_reinstall_full_package))
            SettingsAction(android.R.string.cancel) { pending = false }
        }
    }
}
