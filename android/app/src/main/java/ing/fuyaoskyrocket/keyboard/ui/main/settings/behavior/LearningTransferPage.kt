// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.*
import ing.fuyaoskyrocket.keyboard.data.prefs.NumberSetting
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.utils.appContext
import ing.fuyaoskyrocket.keyboard.utils.dateTimeText
import ing.fuyaoskyrocket.keyboard.utils.toast
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*

private val TransferMode.title get() = if (this == TransferMode.Backup) R.string.sync_backup else R.string.sync_enable
private val periods = listOf(1, 7, 30)
private val periodLabels = listOf(R.string.sync_daily, R.string.sync_weekly, R.string.sync_monthly)
private const val treeAccess = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

/** Retained only for this entry. Never write form values or credentials to saved instance state. */
internal class TransferEditor : ViewModel() {
    var draft by mutableStateOf<TransferDraft?>(null)
        private set

    fun edit(mode: TransferMode, config: TransferConfig?) {
        draft = TransferDraft(mode, config ?: if (mode == TransferMode.Backup)
            TransferConfig(parts = BackupPart.personal) else TransferConfig(parts = BackupPart.languages.keys))
    }

    fun dismiss() {
        draft?.dispose()
        draft = null
    }

    fun save() {
        val active = draft ?: return
        if (active.saving) return
        val config = active.validated() ?: return
        active.saving = true
        LearningTransfers.save(active.mode, config) { success ->
            active.saving = false
            if (success || draft !== active) {
                active.dispose(if (success) config.tree else "")
                if (draft === active) draft = null
            } else active.error = R.string.sync_failed
        }
    }

    override fun onCleared() = dismiss()
}

internal class TransferDraft(val mode: TransferMode, private val initial: TransferConfig) {
    var config by mutableStateOf(initial)
    var dav by mutableStateOf(initial.url.isNotEmpty())
    var saving by mutableStateOf(false)
    var error by mutableIntStateOf(0)
    val secret = TextFieldState()
    val phrase = TextFieldState()
    val repeat = TextFieldState()
    private var grant: Pair<Uri, Int>? = null

    val dirty get() = config != initial || dav != initial.url.isNotEmpty() ||
        secret.text.isNotEmpty() || phrase.text.isNotEmpty() || repeat.text.isNotEmpty()

    fun validated(): TransferConfig? {
        error = 0
        if (!phrase.text.contentEquals(repeat.text)) {
            error = R.string.backup_mismatch
            return null
        }
        val result = config.copy(
            label = config.label.trim(), tree = if (dav) "" else config.tree,
            url = if (dav) config.url.trim() else "", username = if (dav) config.username.trim() else "",
            password = if (dav) secret.text.toString() else "", passphrase = phrase.text.toString()
        )
        return try {
            result.validate(mode)
            require(result.password.none(Char::isISOControl))
            result
        } catch (_: IllegalArgumentException) {
            error = R.string.sync_invalid
            null
        }
    }

    fun selectFolder(uri: Uri) {
        require(uri.scheme == "content" && DocumentsContract.isTreeUri(uri))
        val resolver = appContext.contentResolver
        val old = resolver.persistedUriPermissions.firstOrNull { it.uri == uri }
        var added = treeAccess
        if (old?.isReadPermission == true) added = added and Intent.FLAG_GRANT_READ_URI_PERMISSION.inv()
        if (old?.isWritePermission == true) added = added and Intent.FLAG_GRANT_WRITE_URI_PERMISSION.inv()
        resolver.takePersistableUriPermission(uri, treeAccess)
        if (grant?.first != uri) {
            releaseGrant()
            if (added != 0) grant = uri to added
        }
        config = config.copy(tree = uri.toString())
        error = 0
    }

    private fun releaseGrant(retain: String = "") {
        val (uri, flags) = grant ?: return
        grant = null
        if (uri.toString() == retain || LearningTransfers.states.value.values.any { it.config?.tree == uri.toString() }) return
        runCatching { appContext.contentResolver.releasePersistableUriPermission(uri, flags) }
    }

    fun dispose(retain: String = "") {
        listOf(secret, phrase, repeat).forEach { it.setTextAndPlaceCursorAtEnd("") }
        // An in-flight save owns the grant until its persistent write succeeds or fails.
        if (!saving) releaseGrant(retain)
    }
}

@Composable
internal fun KeyboardPage.LearningTransferPage() {
    val editor = viewModel<TransferEditor>()

    WithHeader(R.string.sync_page) {
        val states by LearningTransfers.states.collectAsStateWithLifecycle()
        val busy = states.values.any { it.busy }
        val running = states.values.any { it.busy && it.message == R.string.sync_running }
        val draft = editor.draft
        val parent = LocalPageHeader.current
        val focus = LocalFocusManager.current
        var discard by remember { mutableStateOf(false) }
        fun back() {
            if (draft == null) parent.back?.invoke()
            else if (!draft.saving) {
                if (draft.dirty) discard = true else editor.dismiss()
            }
        }
        FuyaoBackHandler(draft != null && !discard) { back() }
        val list = rememberScrollState()
        val scroll = if (draft == null) list else key(draft.mode) { rememberScrollState() }
        val title = stringResource(draft?.mode?.title ?: R.string.sync_page)
        CompositionLocalProvider(LocalPageHeader provides PageHeader(title, if (draft == null) parent.back else ::back)) {
            SettingsScaffold(scrollState = scroll, allowSampling = false) { insets ->
                FuyaoPage(state = scroll, padding = insets, safe = false) {
                    if (running) SettingsGroup {
                        ProgressRow(stringResource(R.string.sync_running))
                        SettingsAction(R.string.sync_stop) { LearningTransfers.stop() }
                    }
                    if (states.isEmpty()) {
                        PageProgress(stringResource(R.string.loading))
                    } else if (draft == null) {
                        for (mode in TransferMode.entries) key(mode) {
                            val state = states[mode] ?: LearningTransferState()
                            TransferSummary(mode, state, busy) { editor.edit(mode, state.config) }
                        }
                    } else {
                        TransferForm(draft)
                        SettingsGroup {
                            if (draft.error != 0) NoteText(stringResource(draft.error))
                            SettingsAction(R.string.save, !busy && !draft.saving) {
                                focus.clearFocus()
                                editor.save()
                            }
                            SettingsAction(R.string.sync_cancel_edit, !draft.saving) { back() }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
        if (discard) FuyaoConfirmDialog(true, stringResource(R.string.rime_pending_save),
            stringResource(R.string.rime_discard_changes_title), stringResource(R.string.rime_discard),
            stringResource(android.R.string.cancel), {
                discard = false
                editor.dismiss()
            }, { discard = false })
    }
}

@Composable
private fun TransferSummary(mode: TransferMode, state: LearningTransferState, busy: Boolean, edit: () -> Unit) {
    val config = state.config
    val report = state.report
    val backup = mode == TransferMode.Backup
    var disconnect by remember { mutableStateOf(false) }
    FuyaoSettingsGroup(stringResource(mode.title)) {
        if (config != null) {
            FuyaoSwitchPreference(stringResource(if (backup) R.string.enabled else R.string.sync_active),
                config.enabled, { LearningTransfers.pause(mode, !it) }, enabled = !busy,
                summary = stringResource(if (config.enabled) R.string.sync_ready else R.string.sync_paused))
            if (config.label.isNotBlank()) InfoRow(stringResource(R.string.sync_device), config.label)
            if (config.tree.isNotEmpty()) InfoRow(stringResource(R.string.sync_folder), folderName(config.tree))
            else InfoRow(stringResource(R.string.sync_dav), config.url)
            if (backup) {
                InfoRow(stringResource(R.string.sync_schedule), stringResource(periodLabels[periods.indexOf(config.intervalDays)]))
                InfoRow(stringResource(R.string.sync_backups), "${report.backups.size} / ${config.retention}")
            }
            if (report.lastSuccess > 0) {
                InfoRow(stringResource(R.string.sync_saved), dateTimeText(report.lastSuccess))
                if (!backup) InfoRow(stringResource(R.string.sync_recent),
                    stringResource(if (report.changed) R.string.sync_changed else R.string.sync_no_changes))
            }
        }
        val alreadyShown = !backup && report.lastSuccess > 0 &&
            (state.message == R.string.sync_changed || state.message == R.string.sync_no_changes)
        if (!alreadyShown && state.message != 0 && !state.busy) NoteText(stringResource(state.message))
        NoteText(stringResource(if (backup) R.string.sync_backup_hint else R.string.sync_hint))
        if (config != null) SettingsAction(if (backup) R.string.sync_backup_now else R.string.sync_run, !busy) {
            LearningTransfers.start(mode)
        }
        SettingsAction(if (config == null) R.string.sync_configure else R.string.sync_change, !busy, onClick = edit)
        if (config != null) SettingsAction(R.string.sync_forget, !busy, destructive = true) { disconnect = true }
    }
    if (disconnect && config != null) FuyaoConfirmDialog(true, stringResource(mode.title),
        stringResource(R.string.sync_disconnect), stringResource(R.string.sync_forget), stringResource(android.R.string.cancel),
        { disconnect = false; if (!busy) LearningTransfers.disconnect(mode) }, { disconnect = false })
    if (!backup && config != null) {
        val peers = (report.peers.keys + config.blocked) - config.source
        if (peers.isNotEmpty()) FuyaoSettingsGroup(stringResource(R.string.sync_peers)) {
            for (id in peers.sorted()) key(id) {
                val blocked = id in config.blocked
                val label = report.peers[id].orEmpty().ifBlank { id.take(8) }
                var confirm by remember { mutableStateOf(false) }
                FuyaoSwitchPreference(stringResource(R.string.sync_allow), !blocked, { allowed ->
                    if (allowed) LearningTransfers.block(id, false) else confirm = true
                }, summary = "$label  /  ${id.take(12)}", enabled = !busy)
                if (confirm) FuyaoConfirmDialog(true, label, stringResource(R.string.sync_revoke_note),
                    stringResource(R.string.sync_revoke), stringResource(android.R.string.cancel), {
                        confirm = false
                        if (!busy) LearningTransfers.block(id, true)
                    }, { confirm = false })
            }
        }
    }
}

private fun folderName(tree: String) = runCatching {
    DocumentsContract.getTreeDocumentId(Uri.parse(tree))
}.getOrDefault(tree)

@Composable
private fun TransferForm(draft: TransferDraft) {
    val context = LocalContext.current
    val config = draft.config
    val enabled = !draft.saving
    val backup = draft.mode == TransferMode.Backup
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && !draft.saving && !draft.dav) {
            runCatching { draft.selectFolder(uri) }.onFailure { draft.error = R.string.sync_invalid }
        }
    }
    val plain = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next)
    if (!backup) {
        SettingsGroup {
            FuyaoFormField(config.label, { draft.config = config.copy(label = it.take(48)) },
                Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(16.dp),
                label = stringResource(R.string.sync_device), enabled = enabled, keyboardOptions = plain)
        }
        FuyaoSettingsGroup("", Modifier.selectableGroup()) {
            FuyaoChoiceRow(stringResource(R.string.sync_folder), null, !draft.dav, {
                if (enabled && draft.dav) {
                    draft.dav = false
                    draft.secret.setTextAndPlaceCursorAtEnd("")
                }
            })
            FuyaoChoiceRow(stringResource(R.string.sync_dav), null, draft.dav, {
                if (enabled) draft.dav = true
            })
        }
    }
    SettingsGroup {
        if (draft.dav) {
            Column(Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FuyaoFormField(config.url, { draft.config = draft.config.copy(url = it) }, Modifier.fillMaxWidth(),
                    label = stringResource(R.string.sync_address), enabled = enabled,
                    keyboardOptions = plain.copy(keyboardType = KeyboardType.Uri))
                FuyaoFormField(config.username, { draft.config = draft.config.copy(username = it) }, Modifier.fillMaxWidth(),
                    label = stringResource(R.string.sync_username), enabled = enabled,
                    keyboardOptions = plain.copy(keyboardType = KeyboardType.Email))
                FuyaoPasswordField(draft.secret, stringResource(R.string.sync_secret), Modifier.fillMaxWidth(), enabled)
            }
            FuyaoSwitchPreference(stringResource(R.string.sync_wifi), config.wifiOnly,
                { draft.config = draft.config.copy(wifiOnly = it) }, enabled = enabled)
        } else {
            if (config.tree.isNotEmpty()) InfoRow(stringResource(R.string.sync_folder), folderName(config.tree))
            SettingsAction(R.string.sync_location, enabled) {
                runCatching { picker.launch(config.tree.takeIf { it.isNotEmpty() }?.let(Uri::parse)) }
                    .onFailure { context.toast(R.string.rime_backup_picker_failed) }
            }
        }
    }
    if (backup) SettingsGroup {
        FuyaoChoicePreference(stringResource(R.string.sync_schedule), periodLabels.map { stringResource(it) },
            periods.indexOf(config.intervalDays), { draft.config = draft.config.copy(intervalDays = periods[it]) },
            enabled = enabled)
        NumberSetting(stringResource(R.string.sync_retention), config.retention, 7, 1, 30) {
            if (enabled) draft.config = draft.config.copy(retention = it)
        }
    }
    FuyaoSettingsGroup(stringResource(R.string.lm_terms)) {
        NoteText(stringResource(R.string.sync_scope))
        for (part in BackupPart.languages.keys) key(part) {
            PartRow(part.label, null, part in config.parts, enabled, BackupPart.languages.getValue(part)) {
                val latest = draft.config
                val parts = if (part in latest.parts) latest.parts - part else latest.parts + part
                draft.config = latest.copy(parts = if (!backup && BackupPart.PersonalMandarin !in parts)
                    parts - BackupPart.PersonalModels else parts)
            }
        }
    }
    SettingsGroup {
        val optional = listOf(BackupPart.Dictionaries, BackupPart.PersonalModels) +
            if (backup) listOf(BackupPart.TextModel) else emptyList()
        for (part in optional) key(part) {
            val label = when (part) {
                BackupPart.Dictionaries -> R.string.sync_rime
                BackupPart.PersonalModels -> R.string.sync_models
                else -> R.string.sync_full
            }
            FuyaoSwitchPreference(stringResource(label), part in config.parts, { include ->
                val latest = draft.config
                draft.config = latest.copy(parts = if (include) latest.parts + part else latest.parts - part)
            }, enabled = enabled && (backup || part != BackupPart.PersonalModels || BackupPart.PersonalMandarin in config.parts))
        }
    }
    SettingsGroup {
        NoteText(stringResource(if (backup) R.string.portable_private else R.string.sync_hint))
        Column(Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FuyaoPasswordField(draft.phrase, stringResource(R.string.sync_password), Modifier.fillMaxWidth(), enabled)
            FuyaoPasswordField(draft.repeat, stringResource(R.string.sync_confirm), Modifier.fillMaxWidth(), enabled)
            if (draft.repeat.text.isNotEmpty() && !draft.phrase.text.contentEquals(draft.repeat.text))
                FuyaoText(stringResource(R.string.backup_mismatch), color = AppUiTheme.errorText)
        }
    }
}
