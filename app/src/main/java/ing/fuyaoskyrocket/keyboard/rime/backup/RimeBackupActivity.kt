/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime.backup

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import ing.fuyaoskyrocket.keyboard.ui.compose.drawBehindSystemBars
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.viewModels
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoKeyboardTheme
import ing.fuyaoskyrocket.keyboard.utils.parcelable
import ing.fuyaoskyrocket.keyboard.utils.queryFileName
import java.io.File

class RimeBackupActivity : ComponentActivity() {
    private val model: RimeBackupViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        drawBehindSystemBars()
        if (savedInstanceState == null) receive(intent)
        setContent { FuyaoKeyboardTheme { BackupScreen(model, ::finish) } }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                model.pendingShare.filterNotNull().collect { file ->
                    model.pendingShare.value = null
                    try {
                        startActivity(RimeBackups.shareIntent(file))
                    } catch (_: Exception) {
                        model.reportError(R.string.rime_backup_share_failed)
                    }
                }
            }
        }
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
    var name by mutableStateOf("")
        private set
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
    }

    fun loadName() = runOperation(R.string.rime_backup_read_failed) {
        name = withContext(Dispatchers.IO) { RimeBackups.deviceName() }
        savedName = name
    }

    fun editName(value: String) {
        name = value
        error = null
    }

    fun select(uri: Uri?) {
        pendingRestore = uri?.takeIf { it.scheme == "content" || it.scheme == "file" }
        error = if (pendingRestore == null) R.string.rime_backup_invalid_file else null
    }

    fun cancelRestore() {
        pendingRestore = null
        error = null
    }

    fun reportError(@StringRes message: Int) {
        error = message
    }

    fun saveName() = runOperation(R.string.rime_backup_save_failed) {
        val device = name.trim()
        withContext(Dispatchers.IO) { RimeBackups.rename(device) }
        name = device
        savedName = device
    }

    fun export(restore: Uri? = null) = runOperation(R.string.rime_backup_operation_failed) {
        val device = name.trim()
        val backup = withContext(Dispatchers.IO) {
            if (restore == null) RimeBackups.export(device)
            else RimeBackups.restoreAndExport(restore, device)
        }
        name = device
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
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: BackupAfterMergeException) {
                savedName = name.trim()
                pendingRestore = null
                lastExport = null
                error = R.string.rime_backup_merged_export_failed
            } catch (_: Exception) {
                error = failure
            } finally {
                busy = false
            }
        }
    }
}

@Composable
private fun BackupScreen(model: RimeBackupViewModel, onClose: () -> Unit) {
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) model.select(uri)
    }
    val loaded = model.savedName != null
    val valid = RimeSyncArchive.validDeviceName(model.name.trim())
    val enabled = loaded && !model.busy
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    Icon(
                        painterResource(R.drawable.ic_baseline_arrow_back_24),
                        contentDescription = stringResource(androidx.appcompat.R.string.abc_action_bar_up_description)
                    )
                }
                Text(stringResource(R.string.rime_backup_title), style = MaterialTheme.typography.titleLarge)
            }
            Column(
                Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                OutlinedTextField(
                    value = model.name,
                    onValueChange = model::editName,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.rime_backup_device)) },
                    singleLine = true,
                    enabled = enabled,
                    isError = loaded && !valid,
                    supportingText = {
                        Text(stringResource(if (loaded && !valid) R.string.rime_backup_invalid_name else R.string.rime_backup_device_hint))
                    }
                )
                if (loaded && model.name.trim() != model.savedName) {
                    TextButton(onClick = model::saveName, enabled = enabled && valid) {
                        Text(stringResource(R.string.save))
                    }
                }
                if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                model.error?.let {
                    Text(stringResource(it), color = MaterialTheme.colorScheme.error)
                }
                if (!loaded && !model.busy) {
                    TextButton(onClick = model::loadName) {
                        Text(stringResource(R.string.rime_retry))
                    }
                }
                HorizontalDivider()
                val pending = model.pendingRestore
                if (pending != null) {
                    Text(stringResource(R.string.rime_backup_restore_title), style = MaterialTheme.typography.titleMedium)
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
                        Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    val validExtension = filename?.endsWith(".${RimeSyncArchive.EXTENSION}", ignoreCase = true) == true
                    if (filename != null) {
                        Text(stringResource(if (validExtension) R.string.rime_backup_restore_hint else R.string.rime_backup_invalid_file))
                    }
                    Button(onClick = { model.export(pending) }, enabled = enabled && valid && validExtension) {
                        Text(stringResource(R.string.rime_backup_confirm))
                    }
                    TextButton(onClick = model::cancelRestore, enabled = !model.busy) {
                        Text(stringResource(android.R.string.cancel))
                    }
                } else {
                    Text(stringResource(R.string.rime_backup_export_hint))
                    Button(onClick = { model.export() }, enabled = enabled && valid) {
                        Text(stringResource(R.string.rime_backup_export))
                    }
                    FilledTonalButton(onClick = {
                        try {
                            picker.launch(arrayOf("*/*"))
                        } catch (_: Exception) {
                            model.reportError(R.string.rime_backup_picker_failed)
                        }
                    }, enabled = enabled) {
                        Text(stringResource(R.string.rime_backup_pick))
                    }
                    model.lastExport?.let { file ->
                        Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        TextButton(onClick = { model.pendingShare.value = file }, enabled = enabled) {
                            Text(stringResource(R.string.rime_backup_share_again))
                        }
                    }
                }
            }
        }
    }
}
