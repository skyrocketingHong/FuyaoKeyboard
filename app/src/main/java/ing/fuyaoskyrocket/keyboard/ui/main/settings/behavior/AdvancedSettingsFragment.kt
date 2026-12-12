/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.os.Bundle
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.data.UserDataManager
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceFragment
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsDivider
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.ui.common.withLoadingDialog
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
import ing.fuyaoskyrocket.keyboard.utils.buildDocumentsProviderIntent
import ing.fuyaoskyrocket.keyboard.utils.buildPrimaryStorageIntent
import ing.fuyaoskyrocket.keyboard.utils.formatDateTime
import ing.fuyaoskyrocket.keyboard.utils.importErrorDialog
import ing.fuyaoskyrocket.keyboard.utils.iso8601UTCDateTime
import ing.fuyaoskyrocket.keyboard.utils.queryFileName
import ing.fuyaoskyrocket.keyboard.utils.toast

class AdvancedSettingsFragment : ManagedPreferenceFragment(AppPrefs.getInstance().advanced) {

    private var exportTimestamp = System.currentTimeMillis()

    private lateinit var exportLauncher: ActivityResultLauncher<String>

    private lateinit var importLauncher: ActivityResultLauncher<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        importLauncher =
            registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                if (uri == null) return@registerForActivityResult
                val ctx = requireContext()
                val cr = ctx.contentResolver
                lifecycleScope.withLoadingDialog(ctx) {
                    val name = cr.queryFileName(uri) ?: return@withLoadingDialog
                    if (!name.endsWith(".zip")) {
                        ctx.importErrorDialog(R.string.exception_user_data_filename, name)
                        return@withLoadingDialog
                    }
                    try {
                        val app = KeyboardApplication.getInstance()
                        RimeRepository.importUserData {
                            val input = cr.openInputStream(uri) ?: error("Cannot open archive")
                            val metadata = UserDataManager.import(input).getOrThrow()
                            // Once the preferences and databases have changed, rotation must not
                            // cancel the required restart or re-open them in the old process.
                            app.coroutineScope.launch {
                                try {
                                    AppUtil.showRestartNotification(app)
                                    app.toast(app.getString(R.string.user_data_imported, formatDateTime(metadata.exportTime)))
                                    delay(400L)
                                } finally {
                                    AppUtil.exit()
                                }
                            }
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        ctx.importErrorDialog(e)
                    }
                }
            }
        exportLauncher =
            registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
                if (uri == null) return@registerForActivityResult
                val ctx = requireContext()
                lifecycleScope.withLoadingDialog(ctx) {
                    try {
                        RimeRepository.withUserDataSnapshot {
                            val output = ctx.contentResolver.openOutputStream(uri) ?: error("Cannot open export file")
                            UserDataManager.export(output, exportTimestamp).getOrThrow()
                        }
                    } catch (_: CancellationException) {
                        // noop: allow coroutine cancellation
                    } catch (e: Exception) {
                        e.printStackTrace()
                        ctx.toast(e)
                    }
                }
            }
    }

    @Composable
    override fun ExtraSettings() {
        val ctx = LocalContext.current
        var importing by rememberSaveable { mutableStateOf(false) }
        SettingsGroup {
            SettingsAction(
                R.string.browse_user_data_dir,
                onLongClick = {
                    try {
                        ctx.startActivity(buildPrimaryStorageIntent())
                    } catch (e: Exception) {
                        ctx.toast(e)
                    }
                }
            ) {
                try {
                    ctx.startActivity(buildDocumentsProviderIntent())
                } catch (e: Exception) {
                    ctx.toast(e)
                }
            }
            SettingsDivider()
            SettingsAction(R.string.export_user_data) {
                exportTimestamp = System.currentTimeMillis()
                exportLauncher.launch("FuyaoKeyboard_${iso8601UTCDateTime(exportTimestamp)}.zip")
            }
            SettingsDivider()
            SettingsAction(R.string.import_user_data) { importing = true }
        }
        if (importing) {
            AlertDialog(
                onDismissRequest = { importing = false },
                title = { Text(stringResource(R.string.import_user_data)) },
                text = { Text(stringResource(R.string.confirm_import_user_data)) },
                confirmButton = {
                    TextButton(onClick = {
                        importing = false
                        importLauncher.launch("application/zip")
                    }) { Text(stringResource(android.R.string.ok)) }
                },
                dismissButton = {
                    TextButton(onClick = { importing = false }) { Text(stringResource(android.R.string.cancel)) }
                }
            )
        }
    }
}
