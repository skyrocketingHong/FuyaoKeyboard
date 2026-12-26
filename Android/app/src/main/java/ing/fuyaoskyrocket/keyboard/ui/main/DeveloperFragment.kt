/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main

import ing.fuyaoskyrocket.ui.component.*
import android.os.Debug
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.lm.LogSource
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.data.DataManager
import ing.fuyaoskyrocket.keyboard.daemon.RimeDaemon
import ing.fuyaoskyrocket.keyboard.data.clipboard.ClipboardManager
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceUi
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedSettings
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsDestination
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScreen
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.iso8601UTCDateTime
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim
import ing.fuyaoskyrocket.keyboard.utils.startActivity
import ing.fuyaoskyrocket.keyboard.utils.toast
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DeveloperFragment : ComposeFragment(R.string.developer) {
    // Ask for the destination first so no temporary file has to survive the picker or a rotation.
    private val heapDump = registerForActivityResult(CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) return@registerForActivityResult
        val application = KeyboardApplication.getInstance()
        application.coroutineScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val temp = File.createTempFile("heap-", ".hprof", application.cacheDir)
                    try {
                        Debug.dumpHprofData(temp.absolutePath)
                        val stream = application.contentResolver.openOutputStream(uri)
                            ?: throw IOException(application.getString(R.string.log_save_failed))
                        stream.use { output -> temp.inputStream().use { it.copyTo(output) } }
                    } finally {
                        temp.delete()
                    }
                }
                application.toast(R.string.done)
            } catch (error: Exception) {
                application.toast(error)
            }
        }
    }

    @Composable
    override fun Content() {
        val prefs = AppPrefs.getInstance().internal
        rememberPreferenceRevision(prefs)
        val controls = remember {
            listOf(
                ManagedPreferenceUi.Switch(R.string.editor_info_inspector, prefs.editorInfoInspector.key, false)
            )
        }
        SettingsScreen {
            FuyaoSettingsGroup(stringResource(R.string.settings_logs)) {
                VerboseLogSwitch()
                for (source in LogSource.entries) {
                    SettingsDestination(source.title, summary = stringResource(
                        if (source.preference.getValue()) R.string.lm_recording else R.string.lm_paused
                    )) { navigateWithAnim(SettingsRoute.ModelLog(source.name)) }
                }
                SettingsDestination(R.string.real_time_logs, summary = stringResource(
                    if (prefs.liveLog.getValue()) R.string.lm_recording else R.string.lm_paused
                )) { startActivity<LogActivity>() }
                SettingsDestination(R.string.crash_logs, summary = stringResource(
                    if (prefs.crashLog.getValue()) R.string.lm_recording else R.string.lm_paused
                )) { startActivity<LogActivity> { putExtra(LogActivity.SAVED_CRASH, true) } }
            }
            FuyaoSettingsGroup(stringResource(R.string.settings_diagnostics)) {
                SettingsDestination(R.string.voice_diagnostics) { navigateWithAnim(SettingsRoute.VoiceDiagnostics) }
                SettingsDestination(R.string.rime_hyperos_diagnostics, summary = stringResource(R.string.rime_diagnostics_hint)) {
                    navigateWithAnim(SettingsRoute.HyperOsDiagnostics)
                }
            }
            ManagedSettings(prefs, controls, groupTitle = R.string.settings_debug)
            SettingsGroup {
                SettingsAction(R.string.capture_heap_dump) {
                    val ctx = requireContext()
                    val timestamp = iso8601UTCDateTime().replace(':', '_')
                    runCatching { heapDump.launch("${ctx.packageName}_$timestamp.hprof") }
                        .onFailure { ctx.toast(it) }
                }
            }
            FuyaoSettingsGroup(stringResource(R.string.settings_engine_tools)) {
                ConfirmAction(R.string.restart_rime_instance, R.string.restart_rime_instance_confirm) {
                    RimeDaemon.restartRime()
                }
                ConfirmAction(R.string.delete_and_sync_data, R.string.delete_and_sync_data_message, R.string.synced) {
                    withContext(Dispatchers.IO) { DataManager.deleteAndSync() }
                }
            }
            FuyaoSettingsGroup(stringResource(R.string.settings_cleanup)) {
                ConfirmAction(R.string.clear_clb_db, R.string.clear_clp_db_confirm) {
                    withContext(Dispatchers.IO) { ClipboardManager.nukeTable() }
                }
            }
        }
    }

    @Composable
    private fun ConfirmAction(
        @StringRes title: Int,
        @StringRes message: Int,
        @StringRes success: Int = R.string.done,
        action: suspend () -> Unit
    ) {
        var confirming by rememberSaveable { mutableStateOf(false) }
        val destructive = title != R.string.restart_rime_instance
        SettingsAction(title, destructive = destructive) { confirming = true }
        FuyaoDialog(show = confirming, onDismissRequest = { confirming = false },
            title = stringResource(title), summary = stringResource(message)) {
            DialogButtons(stringResource(title), true, { confirming = false },
                destructive = destructive) {
                confirming = false
                val ctx = requireContext().applicationContext
                lifecycleScope.launch {
                    try {
                        action()
                        ctx.toast(success)
                    } catch (error: Exception) {
                        ctx.toast(error)
                    }
                }
            }
        }
    }
}

@Composable
internal fun VerboseLogSwitch() {
    val prefs = AppPrefs.getInstance().internal
    rememberPreferenceRevision(prefs)
    FuyaoSwitchPreference(stringResource(R.string.verbose_log), prefs.verboseLog.getValue(),
        prefs.verboseLog::setValue, summary = stringResource(R.string.verbose_log_summary))
}
