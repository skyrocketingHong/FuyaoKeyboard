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
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScreen
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.lm.InputModel
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim

class MainFragment : ComposeFragment(R.string.app_name) {

    @Composable
    override fun Content() {
        val theme = ThemeManager.prefs
        rememberPreferenceRevision(theme)
        val style = stringResource(theme.skin.getValue().stringRes)
        val app = AppPrefs.getInstance()
        rememberPreferenceRevision(app.keyboard)
        rememberPreferenceRevision(app.voice)
        rememberPreferenceRevision(app.clipboard)
        val mode = app.keyboard.inputModel.getValue()
        val modelSummary = if (mode == InputModel.Local) {
            "${stringResource(mode.stringRes)} / ${stringResource(app.keyboard.lmDevice.getValue().stringRes)}"
        } else stringResource(mode.stringRes)
        KeyboardPreferences {
            val shared = this
            SettingsScreen {
                FuyaoSettingsGroup(stringResource(R.string.settings_input_models)) {
                    Destination(R.string.rime_title, R.drawable.ic_status_rime, SettingsRoute.Rime,
                        stringResource(R.string.settings_rime_summary))
                    Destination(R.string.lm_mode, R.drawable.ic_ms_auto_awesome, SettingsRoute.InputModel, modelSummary)
                    Destination(R.string.voice_input_title, R.drawable.ic_ms_mic, SettingsRoute.Voice,
                        stringResource(app.voice.insertModes[app.voice.insertModeIndex]))
                }
                FuyaoSettingsGroup(stringResource(R.string.settings_group_keyboard)) {
                    Destination(R.string.keyboard_settings, R.drawable.ic_ms_keyboard, SettingsRoute.VirtualKeyboard, style)
                    Destination(R.string.typing_settings, R.drawable.ic_ms_gesture, SettingsRoute.Typing)
                    Destination(R.string.emoji_and_symbols, R.drawable.ic_ms_emoji_emotions, SettingsRoute.Symbol)
                    Destination(R.string.clipboard, R.drawable.ic_ms_assignment, SettingsRoute.Clipboard,
                        stringResource(if (app.clipboard.clipboardListening.getValue())
                            R.string.settings_clip_history else R.string.phrases))
                }
                FuyaoSettingsGroup(stringResource(R.string.settings_group_app)) {
                    shared.Item(SettingsItem.Language)
                    shared.Item(SettingsItem.Appearance)
                    shared.Item(SettingsItem.Style)
                    shared.Item(SettingsItem.Color)
                    shared.Item(SettingsItem.AppIcon)
                }
                shared.Interaction()
                FuyaoSettingsGroup(stringResource(R.string.settings_tools)) {
                    Destination(R.string.portable_title, R.drawable.ic_ms_settings_backup_restore, SettingsRoute.Backup)
                    Destination(R.string.rime_backup_title, R.drawable.ic_ms_settings_backup_restore,
                        SettingsRoute.RimeBackup)
                    Destination(R.string.settings_data_and_advanced, R.drawable.ic_ms_tune, SettingsRoute.Advanced)
                    Destination(R.string.developer, R.drawable.ic_ms_developer_mode, SettingsRoute.Developer)
                }
                FuyaoSettingsGroup("") {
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
