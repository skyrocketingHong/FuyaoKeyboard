/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.runtime.Composable
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsDestination
import ing.fuyaoskyrocket.keyboard.data.prefs.PreferenceGroup
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim

import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceFragment

class ClipboardSettingsFragment : ManagedPreferenceFragment(AppPrefs.getInstance().clipboard) {
    @Composable override fun Preferences() = with(AppPrefs.getInstance().clipboard) {
        SettingsGroup { SettingsDestination(R.string.phrases) { navigateWithAnim(SettingsRoute.Phrases()) } }
        PreferenceGroup(R.string.settings_clip_privacy, clipboardListening, clipboardHistoryLimit, clipboardMaskSensitive)
        PreferenceGroup(R.string.settings_clip_paste, clipboardSuggestion, clipboardItemTimeout,
            clipboardSegmentation, clipboardReturnAfterPaste)
    }
}
