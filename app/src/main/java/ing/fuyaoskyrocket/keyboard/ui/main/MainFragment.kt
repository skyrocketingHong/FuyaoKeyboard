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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.rime.backup.RimeBackupActivity
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim
import ing.fuyaoskyrocket.keyboard.utils.startActivity
import ing.fuyaoskyrocket.keyboard.utils.toast

class MainFragment : ComposeFragment() {

    @Composable
    override fun Content() {
        FuyaoScreen {
            Column(
                modifier = Modifier.align(Alignment.CenterHorizontally)
                    .widthIn(max = 700.dp).fillMaxWidth()
                    .verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsGroup {
                    Destination(R.string.rime_title, R.drawable.gb_key_globe, SettingsRoute.Rime,
                        stringResource(R.string.settings_rime_summary))
                    Destination(R.string.rime_backup_title, R.drawable.ic_baseline_settings_backup_restore_24) {
                        startActivity<RimeBackupActivity>()
                    }
                }
                SectionHeader(stringResource(R.string.settings_group_keyboard))
                SettingsGroup {
                    Destination(R.string.theme, R.drawable.gb_key_palette, SettingsRoute.Theme,
                        stringResource(ThemeManager.prefs.skin.getValue().stringRes))
                    Destination(R.string.virtual_keyboard, R.drawable.gb_key_keyboard, SettingsRoute.VirtualKeyboard)
                    Destination(R.string.candidates_window, R.drawable.gb_key_menu, SettingsRoute.CandidatesWindow)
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
        ListItem(
            headlineContent = { Text(stringResource(label)) },
            supportingContent = summary?.let { { Text(it) } },
            leadingContent = { Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary) },
            modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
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
