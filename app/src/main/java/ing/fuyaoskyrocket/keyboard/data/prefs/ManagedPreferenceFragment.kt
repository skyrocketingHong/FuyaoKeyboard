/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.data.prefs

import androidx.compose.runtime.Composable
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScreen

abstract class ManagedPreferenceFragment(private val preferenceProvider: ManagedPreferenceCategory) :
    ComposeFragment(preferenceProvider.title) {

    @Composable
    override fun Content() {
        SettingsScreen {
            Preferences()
            ExtraSettings()
        }
    }

    @Composable
    protected open fun Preferences() = ManagedSettings(preferenceProvider)

    @Composable
    protected open fun ExtraSettings() {}

    override fun onStop() {
        AppPrefs.getInstance().syncToDeviceEncryptedStorage()
        super.onStop()
    }
}
