/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

import android.os.Debug
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.data.DataManager
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceUi
import org.fcitx.fcitx5.android.data.prefs.ManagedSettings
import org.fcitx.fcitx5.android.data.prefs.SettingsAction
import org.fcitx.fcitx5.android.data.prefs.SettingsDivider
import org.fcitx.fcitx5.android.data.prefs.SettingsGroup
import org.fcitx.fcitx5.android.ui.compose.ComposeFragment
import org.fcitx.fcitx5.android.ui.compose.FuyaoScreen
import org.fcitx.fcitx5.android.ui.compose.SectionHeader
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.iso8601UTCDateTime
import org.fcitx.fcitx5.android.utils.navigateWithAnim
import org.fcitx.fcitx5.android.utils.setupForest
import org.fcitx.fcitx5.android.utils.startActivity
import org.fcitx.fcitx5.android.utils.toast
import timber.log.Timber
import java.io.File
import java.io.IOException

class DeveloperFragment : ComposeFragment() {
    // Ask for the destination first so no temporary file has to survive the picker or a rotation.
    private val heapDump = registerForActivityResult(CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) return@registerForActivityResult
        val application = FcitxApplication.getInstance()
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
        val controls = remember {
            listOf(
                ManagedPreferenceUi.Switch(R.string.verbose_log, prefs.verboseLog.key, false),
                ManagedPreferenceUi.Switch(R.string.editor_info_inspector, prefs.editorInfoInspector.key, false)
            )
        }
        DisposableEffect(prefs) {
            val listener = ManagedPreference.OnChangeListener<Boolean> { _, verbose ->
                Timber.setupForest(verbose)
                FcitxDaemon.getFirstConnectionOrNull()?.runIfReady { setLogRule(verbose) }
            }
            prefs.verboseLog.registerOnChangeListener(listener)
            onDispose { prefs.verboseLog.unregisterOnChangeListener(listener) }
        }
        FuyaoScreen {
            Column(
                modifier = Modifier.align(Alignment.CenterHorizontally)
                    .widthIn(max = 700.dp).fillMaxWidth()
                    .verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SettingsGroup {
                    SettingsAction(R.string.real_time_logs) { startActivity<LogActivity>() }
                    SettingsDivider()
                    SettingsAction(R.string.capture_heap_dump) {
                        val ctx = requireContext()
                        val timestamp = iso8601UTCDateTime().replace(':', '_')
                        runCatching { heapDump.launch("${ctx.packageName}_$timestamp.hprof") }
                            .onFailure { ctx.toast(it) }
                    }
                }
                ManagedSettings(prefs, controls)
                SectionHeader(stringResource(R.string.settings_engine_tools))
                SettingsGroup {
                    SettingsAction(R.string.input_methods) { navigateWithAnim(SettingsRoute.InputMethodList) }
                    SettingsDivider()
                    SettingsAction(R.string.global_options) { navigateWithAnim(SettingsRoute.GlobalConfig) }
                    SettingsDivider()
                    SettingsAction(R.string.addons) { navigateWithAnim(SettingsRoute.AddonList) }
                }
                SettingsGroup {
                    ConfirmAction(R.string.restart_fcitx_instance, R.string.restart_fcitx_instance_confirm) {
                        FcitxDaemon.restartFcitx()
                    }
                    SettingsDivider()
                    ConfirmAction(R.string.delete_and_sync_data, R.string.delete_and_sync_data_message, R.string.synced) {
                        withContext(Dispatchers.IO) { DataManager.deleteAndSync() }
                    }
                    SettingsDivider()
                    ConfirmAction(R.string.clear_clb_db, R.string.clear_clp_db_confirm) {
                        withContext(Dispatchers.IO) { ClipboardManager.nukeTable() }
                    }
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
        SettingsAction(title) { confirming = true }
        if (!confirming) return
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(title)) },
            text = { Text(stringResource(message)) },
            confirmButton = {
                TextButton(onClick = {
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
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(android.R.string.cancel)) }
            }
        )
    }
}
