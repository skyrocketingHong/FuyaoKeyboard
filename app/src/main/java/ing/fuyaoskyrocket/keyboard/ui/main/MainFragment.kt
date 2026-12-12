/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.rime.backup.RimeBackupActivity
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScreen
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim
import ing.fuyaoskyrocket.keyboard.utils.startActivity
import ing.fuyaoskyrocket.keyboard.utils.toast
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

class MainFragment : ComposeFragment(R.string.app_name) {

    @Composable
    override fun Content() {
        val theme = ThemeManager.prefs
        rememberPreferenceRevision(theme)
        val style = stringResource(theme.skin.getValue().stringRes)
        SettingsScreen {
            SettingsGroup {
                Destination(R.string.rime_title, R.drawable.ic_status_rime, SettingsRoute.Rime,
                    stringResource(R.string.settings_rime_summary))
                Destination(R.string.rime_backup_title, R.drawable.ic_baseline_settings_backup_restore_24) {
                    startActivity<RimeBackupActivity>()
                }
            }
            SectionHeader(stringResource(R.string.settings_group_keyboard))
            SettingsGroup {
                Destination(R.string.keyboard_settings, R.drawable.gb_key_keyboard, SettingsRoute.VirtualKeyboard, style)
                Destination(R.string.typing_settings, R.drawable.gb_key_cursor, SettingsRoute.Typing)
                Destination(R.string.voice_input_title, R.drawable.gb_key_mic, SettingsRoute.Voice)
                Destination(R.string.emoji_and_symbols, R.drawable.gb_key_emoji, SettingsRoute.Symbol)
                Destination(R.string.clipboard, R.drawable.gb_key_clipboard, SettingsRoute.Clipboard)
            }
            SectionHeader(stringResource(R.string.settings_group_app))
            SettingsGroup {
                Destination(R.string.settings_app_language, R.drawable.gb_key_globe) {
                    openLanguageSettings()
                }
                Destination(R.string.settings_data_and_advanced, R.drawable.ic_baseline_tune_24, SettingsRoute.Advanced)
                Destination(R.string.developer, R.drawable.gb_key_settings, SettingsRoute.Developer)
                Destination(R.string.about, R.drawable.gb_key_info, SettingsRoute.About)
            }
        }
    }

    @Composable
    private fun Destination(
        @StringRes label: Int,
        @DrawableRes icon: Int,
        route: SettingsRoute,
        summary: String? = null
    ) = Destination(label, icon, summary) { navigateWithAnim(route) }

    @Composable
    private fun Destination(
        @StringRes label: Int,
        @DrawableRes icon: Int,
        summary: String? = null,
        onClick: () -> Unit
    ) {
        ArrowPreference(
            title = stringResource(label), summary = summary,
            startAction = { Icon(painterResource(icon), null, tint = MiuixTheme.colorScheme.primary) },
            onClick = onClick
        )
    }

    private fun openLanguageSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", requireContext().packageName, null))
            )
        } catch (_: ActivityNotFoundException) {
            requireContext().toast(R.string.settings_app_language_unavailable)
        }
    }
}
