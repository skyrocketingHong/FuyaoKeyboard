/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main

import ing.fuyaoskyrocket.keyboard.ui.compose.KeyboardPreferences
import ing.fuyaoskyrocket.ui.app.SettingsItem
import ing.fuyaoskyrocket.ui.component.FuyaoNavigationPreference
import ing.fuyaoskyrocket.ui.component.FuyaoSettingsGroup
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScreen
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim

class MainFragment : ComposeFragment(R.string.app_name) {

    @Composable
    override fun Content() {
        val theme = ThemeManager.prefs
        rememberPreferenceRevision(theme)
        val style = stringResource(theme.skin.getValue().stringRes)
        KeyboardPreferences {
            val shared = this
            SettingsScreen {
                SettingsGroup {
                    Destination(R.string.rime_title, R.drawable.ic_status_rime, SettingsRoute.Rime,
                        stringResource(R.string.settings_rime_summary))
                    Destination(R.string.rime_backup_title, R.drawable.ic_baseline_settings_backup_restore_24,
                        SettingsRoute.RimeBackup)
                }
                FuyaoSettingsGroup(stringResource(R.string.settings_group_keyboard)) {
                    Destination(R.string.keyboard_settings, R.drawable.gb_key_keyboard, SettingsRoute.VirtualKeyboard, style)
                    Destination(R.string.typing_settings, R.drawable.gb_key_cursor, SettingsRoute.Typing)
                    Destination(R.string.voice_input_title, R.drawable.gb_key_mic, SettingsRoute.Voice)
                    Destination(R.string.emoji_and_symbols, R.drawable.gb_key_emoji, SettingsRoute.Symbol)
                    Destination(R.string.clipboard, R.drawable.gb_key_clipboard, SettingsRoute.Clipboard)
                }
                FuyaoSettingsGroup(stringResource(R.string.settings_group_app)) {
                    shared.Item(SettingsItem.Language)
                    shared.Item(SettingsItem.Appearance)
                    shared.Item(SettingsItem.Style)
                    shared.Item(SettingsItem.Color)
                }
                shared.Interaction()
                FuyaoSettingsGroup("") {
                    Destination(R.string.settings_data_and_advanced, R.drawable.ic_baseline_tune_24, SettingsRoute.Advanced)
                    Destination(R.string.developer, R.drawable.gb_key_settings, SettingsRoute.Developer)
                    shared.Item(SettingsItem.About)
                }
            }
        }
    }

    @Composable
    private fun Destination(
        @StringRes label: Int,
        @DrawableRes icon: Int,
        route: SettingsRoute,
        summary: String? = null
    ) {
        FuyaoNavigationPreference(
            title = stringResource(label), summary = summary, onOpen = { navigateWithAnim(route) },
            materialIcon = ImageVector.vectorResource(icon)
        )
    }
}
