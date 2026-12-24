/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceFragment
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsDestination
import ing.fuyaoskyrocket.keyboard.data.prefs.PreferenceGroup
import ing.fuyaoskyrocket.ui.component.FuyaoSettingsGroup
import ing.fuyaoskyrocket.keyboard.utils.buildDocumentsProviderIntent
import ing.fuyaoskyrocket.keyboard.utils.buildPrimaryStorageIntent
import ing.fuyaoskyrocket.keyboard.utils.toast

class AdvancedSettingsFragment : ManagedPreferenceFragment(AppPrefs.getInstance().advanced) {
    @Composable
    override fun Preferences() = with(AppPrefs.getInstance().advanced) {
        PreferenceGroup(R.string.settings_input_compat, remoteInputCompatibility, ignoreSystemCursor)
        PreferenceGroup(R.string.settings_display, keyboardHeightPercentBase, disableAnimation)
    }

    @Composable
    override fun ExtraSettings() {
        val ctx = LocalContext.current
        FuyaoSettingsGroup(stringResource(R.string.settings_local_data)) {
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
            SettingsDestination(R.string.portable_title) { navigateWithAnim(SettingsRoute.Backup()) }
        }
    }
}
