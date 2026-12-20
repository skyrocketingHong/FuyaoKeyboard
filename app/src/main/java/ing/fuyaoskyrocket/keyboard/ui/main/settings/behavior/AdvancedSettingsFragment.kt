/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.viewModels
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceFragment
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsDestination
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.utils.buildDocumentsProviderIntent
import ing.fuyaoskyrocket.keyboard.utils.buildPrimaryStorageIntent
import ing.fuyaoskyrocket.keyboard.utils.iso8601UTCDateTime
import ing.fuyaoskyrocket.keyboard.utils.toast

class AdvancedSettingsFragment : ManagedPreferenceFragment(AppPrefs.getInstance().advanced) {
    private val model: UserDataViewModel by viewModels()
    private val importLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let(model::inspect)
    }
    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri?.let(model::export)
    }

    @Composable
    override fun ExtraSettings() {
        val ctx = LocalContext.current
        val transfer by model.state.collectAsState()
        SettingsGroup {
            SettingsDestination(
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
            SettingsAction(R.string.export_user_data, enabled = transfer == null) {
                model.exportTimestamp = System.currentTimeMillis()
                exportLauncher.launch("FuyaoKeyboard_${iso8601UTCDateTime(model.exportTimestamp)}.zip")
            }
            SettingsAction(R.string.import_user_data, enabled = transfer == null) {
                importLauncher.launch("application/zip")
            }
        }
        UserDataDialog(transfer, model)
    }
}
