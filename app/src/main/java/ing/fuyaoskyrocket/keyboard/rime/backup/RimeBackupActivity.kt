/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.backup

import ing.fuyaoskyrocket.ui.component.FuyaoLinearProgress
import ing.fuyaoskyrocket.ui.component.FuyaoTextField
import ing.fuyaoskyrocket.ui.component.FuyaoPasswordField
import ing.fuyaoskyrocket.ui.component.FuyaoSwitchPreference
import ing.fuyaoskyrocket.ui.component.FuyaoTonalButton
import ing.fuyaoskyrocket.ui.component.FuyaoText
import ing.fuyaoskyrocket.ui.component.FuyaoSettingsSurface
import ing.fuyaoskyrocket.ui.component.FuyaoButton
import ing.fuyaoskyrocket.ui.AppUiTheme
import androidx.fragment.app.viewModels as fragmentViewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.viewModels
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsTheme
import ing.fuyaoskyrocket.keyboard.ui.compose.LocalPageHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.PageHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.drawBehindSystemBars
import ing.fuyaoskyrocket.keyboard.utils.parcelable
import ing.fuyaoskyrocket.keyboard.utils.queryFileName
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RimeBackupFragment : ComposeFragment(R.string.rime_backup_title) {
    private val model: RimeBackupViewModel by fragmentViewModels()

    @Composable
    override fun Content() {
        BackupScreen(model) { requireActivity().onBackPressedDispatcher.onBackPressed() }
    }
}

/** External archive intents keep their own task entry and URI grant. */
class RimeBackupActivity : ComponentActivity() {
    private val model: RimeBackupViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        drawBehindSystemBars()
        if (savedInstanceState == null) receive(intent)
        setContent { SettingsTheme { BackupScreen(model, ::finish) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW && intent.action != Intent.ACTION_SEND) return
        val uri = runCatching {
            if (intent.action == Intent.ACTION_VIEW) intent.data else {
                intent.parcelable<Uri>(Intent.EXTRA_STREAM)
                    ?: intent.clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.uri
            }
        }.getOrNull()
        model.select(uri)
    }
}

internal class RimeBackupViewModel : ViewModel() {
    val deviceName = TextFieldState()
    val name get() = deviceName.text.toString()
    var learning by mutableStateOf(false)
    var history by mutableStateOf(false)
    var full by mutableStateOf(false)
    val needsPassword get() = learning || full
    val password = TextFieldState()
    val repeat = TextFieldState()
    val ready get() = !needsPassword || (password.text.length in 12..256 && password.text.isNotBlank() &&
        (pendingRestore != null || password.text.contentEquals(repeat.text)))

    fun clearPasswords() {
        password.setTextAndPlaceCursorAtEnd("")
        repeat.setTextAndPlaceCursorAtEnd("")
    }

    override fun onCleared() = clearPasswords()
    var savedName by mutableStateOf<String?>(null)
        private set
    var pendingRestore by mutableStateOf<Uri?>(null)
        private set
    var lastExport by mutableStateOf<File?>(null)
        private set
    val pendingShare = MutableStateFlow<File?>(null)
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<Int?>(null)
        private set

    init {
        loadName()
        viewModelScope.launch {
            snapshotFlow { name }.drop(1).collect { if (!busy && it != savedName) error = null }
        }
    }

    fun loadName() = runOperation(R.string.rime_backup_read_failed) {
        deviceName.setTextAndPlaceCursorAtEnd(withContext(Dispatchers.IO) { RimeBackups.deviceName() })
        savedName = name
    }

    fun select(uri: Uri?) {
        clearPasswords()
        pendingRestore = uri?.takeIf { it.scheme == "content" || it.scheme == "file" }
        error = if (pendingRestore == null) R.string.rime_backup_invalid_file else null
    }

    fun cancelRestore() {
        clearPasswords()
        pendingRestore = null
        error = null
    }

    fun reportError(@StringRes message: Int) {
        error = message
    }

    fun saveName() = runOperation(R.string.rime_backup_save_failed) {
        val device = name.trim()
        withContext(Dispatchers.IO) { RimeBackups.rename(device) }
        deviceName.setTextAndPlaceCursorAtEnd(device)
        savedName = device
    }

    fun export(restore: Uri? = null) = runOperation(R.string.rime_backup_operation_failed) {
        val device = name.trim()
        require(ready)
        val chars = password.text.let { text -> CharArray(text.length) { text[it] } }
        clearPasswords()
        val backup = BackupProtection(learning, learning && history, full, chars).use { protection ->
            withContext(Dispatchers.IO) {
                if (restore == null) RimeBackups.export(device, protection)
                else RimeBackups.restoreAndExport(restore, device, protection)
            }
        }
        deviceName.setTextAndPlaceCursorAtEnd(device)
        savedName = device
        if (pendingRestore == restore) pendingRestore = null
        lastExport = backup
        pendingShare.value = backup
    }

    private fun runOperation(@StringRes failure: Int, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            val gate = ing.fuyaoskyrocket.keyboard.data.BackupTransfer.gate
            if (!gate.tryLock()) {
                busy = false
                error = R.string.lm_busy
                return@launch
            }
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: BackupPasswordException) {
                error = R.string.backup_failed
            } catch (_: BackupAfterMergeException) {
                savedName = name.trim()
                pendingRestore = null
                lastExport = null
                error = R.string.rime_backup_merged_export_failed
            } catch (_: Exception) {
                error = failure
            } finally {
                gate.unlock()
                busy = false
            }
        }
    }
}

@Composable
private fun BackupScreen(model: RimeBackupViewModel, onClose: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    LaunchedEffect(owner, model) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            model.pendingShare.filterNotNull().collect { file ->
                model.pendingShare.value = null
                try {
                    context.startActivity(RimeBackups.shareIntent(file))
                } catch (_: Exception) {
                    model.reportError(R.string.rime_backup_share_failed)
                }
            }
        }
    }
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) model.select(uri)
    }
    val loaded = model.savedName != null
    val valid = RimeSyncArchive.validDeviceName(model.name.trim())
    val enabled = loaded && !model.busy
    val header = PageHeader(stringResource(R.string.rime_backup_title), onClose)
    CompositionLocalProvider(LocalPageHeader provides header) {
        SettingsScreen(privateContent = true) {
            SettingsGroup {
                Column(Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FuyaoTextField(state = model.deviceName, modifier = Modifier.fillMaxWidth(),
                        label = stringResource(R.string.rime_backup_device), enabled = enabled,
                        lineLimits = TextFieldLineLimits.SingleLine)
                    FuyaoText(stringResource(if (loaded && !valid) R.string.rime_backup_invalid_name
                        else R.string.rime_backup_device_hint), style = AppUiTheme.textStyles.body,
                        color = if (loaded && !valid) AppUiTheme.errorText
                            else AppUiTheme.palette.muted)
                    if (loaded && model.name.trim() != model.savedName) {
                        FuyaoButton(stringResource(R.string.save), onClick = model::saveName,
                            enabled = enabled && valid, modifier = Modifier.fillMaxWidth())
                    }
                    if (model.busy) FuyaoLinearProgress(Modifier.fillMaxWidth())
                    model.error?.let { FuyaoText(stringResource(it), color = AppUiTheme.errorText) }
                    if (!loaded && !model.busy) FuyaoTonalButton(stringResource(R.string.rime_retry),
                        onClick = model::loadName, modifier = Modifier.fillMaxWidth())
                }
            }
            val pending = model.pendingRestore
            SettingsGroup {
                FuyaoSwitchPreference(stringResource(R.string.backup_learning), model.learning, {
                    model.learning = it
                    if (!it) model.history = false
                    if (!model.needsPassword) model.clearPasswords()
                }, summary = stringResource(R.string.backup_learning_hint), enabled = enabled)
                if (model.learning) {
                    FuyaoSwitchPreference(stringResource(R.string.backup_history), model.history,
                        { model.history = it }, enabled = enabled)
                }
                FuyaoSwitchPreference(stringResource(R.string.backup_full), model.full, {
                    model.full = it
                    if (!model.needsPassword) model.clearPasswords()
                }, summary = stringResource(if (model.full) R.string.backup_full_hint else R.string.backup_compatible),
                    enabled = enabled)
                if (model.needsPassword) {
                    Column(Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        FuyaoPasswordField(model.password, stringResource(R.string.backup_password),
                            Modifier.fillMaxWidth(), enabled = enabled)
                        if (pending == null) FuyaoPasswordField(model.repeat, stringResource(R.string.backup_repeat),
                            Modifier.fillMaxWidth(), enabled = enabled)
                        FuyaoText(stringResource(R.string.backup_warning), style = AppUiTheme.textStyles.body)
                    }
                }
            }
            if (pending != null) {
                SettingsGroup {
                    Column(Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        FuyaoText(stringResource(R.string.rime_backup_restore_title), style = AppUiTheme.textStyles.itemTitle)
                        val resolver = LocalContext.current.contentResolver
                        val filename by produceState<String?>(initialValue = null, key1 = pending) {
                            value = null
                            value = withContext(Dispatchers.IO) {
                                val displayName = if (pending.scheme == "content") {
                                    runCatching { resolver.queryFileName(pending) }.getOrNull() ?: pending.lastPathSegment
                                } else pending.lastPathSegment
                                displayName?.filterNot(Char::isISOControl)
                            }
                        }
                        filename?.let {
                            FuyaoText(it, style = AppUiTheme.textStyles.body)
                        }
                        val validExtension = filename?.endsWith(".${RimeSyncArchive.EXTENSION}", ignoreCase = true) == true
                        if (filename != null) {
                            FuyaoText(stringResource(if (validExtension) R.string.rime_backup_restore_hint else R.string.rime_backup_invalid_file))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            FuyaoTonalButton(stringResource(android.R.string.cancel), onClick = model::cancelRestore,
                                enabled = !model.busy, modifier = Modifier.weight(1f))
                            FuyaoButton(stringResource(R.string.rime_backup_confirm), onClick = { model.export(pending) },
                                enabled = enabled && valid && validExtension && model.ready, modifier = Modifier.weight(1f))
                        }
                    }
                }
            } else {
                SettingsGroup {
                    Column(Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        FuyaoText(stringResource(R.string.rime_backup_export_hint))
                        FuyaoButton(stringResource(R.string.rime_backup_export), onClick = { model.export() },
                            enabled = enabled && valid && model.ready, modifier = Modifier.fillMaxWidth())
                        model.lastExport?.let { file ->
                            FuyaoText(file.name, style = AppUiTheme.textStyles.body)
                            FuyaoTonalButton(stringResource(R.string.rime_backup_share_again),
                                onClick = { model.pendingShare.value = file }, enabled = enabled,
                                modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
                SettingsGroup {
                    ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction(R.string.rime_backup_pick, enabled = enabled) {
                        try {
                            picker.launch(arrayOf("*/*"))
                        } catch (_: Exception) {
                            model.reportError(R.string.rime_backup_picker_failed)
                        }
                    }
                }
            }
        }
    }
}
