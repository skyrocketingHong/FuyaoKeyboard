/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.MenuProvider
import androidx.lifecycle.Lifecycle
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.compose.ComposeFragment
import org.fcitx.fcitx5.android.ui.compose.FuyaoScreen
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.item
import org.fcitx.fcitx5.android.utils.navigateWithAnim
import org.fcitx.fcitx5.android.utils.toast

class MainFragment : ComposeFragment() {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().addMenuProvider(AboutMenuProvider(), viewLifecycleOwner, Lifecycle.State.STARTED)
    }

    @Composable
    override fun Content() {
        FuyaoScreen {
            LazyColumn(
                modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 680.dp).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
            ) {
                setting(
                    R.string.rime_title, R.drawable.ic_baseline_language_24, SettingsRoute.Rime,
                    summary = R.string.settings_rime_summary
                )
                section(R.string.settings_group_keyboard)
                setting(R.string.virtual_keyboard, R.drawable.ic_baseline_keyboard_24, SettingsRoute.VirtualKeyboard)
                setting(R.string.theme, R.drawable.ic_baseline_palette_24, SettingsRoute.Theme)
                setting(R.string.candidates_window, R.drawable.ic_baseline_list_alt_24, SettingsRoute.CandidatesWindow)
                setting(R.string.emoji_and_symbols, R.drawable.ic_baseline_emoji_symbols_24, SettingsRoute.Symbol)
                setting(R.string.clipboard, R.drawable.ic_clipboard, SettingsRoute.Clipboard)
                section(R.string.settings_group_app)
                setting(R.string.settings_app_language, R.drawable.ic_baseline_language_24, onClick = ::openLanguageSettings)
                setting(R.string.settings_data_and_advanced, R.drawable.ic_baseline_more_horiz_24, SettingsRoute.Advanced)
            }
        }
    }

    private fun LazyListScope.section(@StringRes label: Int) {
        item(key = label) {
            HorizontalDivider(Modifier.padding(top = 10.dp))
            Text(
                text = stringResource(label),
                modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp)
                    .semantics { heading() },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    private fun LazyListScope.setting(
        @StringRes label: Int,
        @DrawableRes icon: Int,
        route: SettingsRoute,
        @StringRes summary: Int? = null
    ) = setting(label, icon, summary) { navigateWithAnim(route) }

    private fun LazyListScope.setting(
        @StringRes label: Int,
        @DrawableRes icon: Int,
        @StringRes summary: Int? = null,
        onClick: () -> Unit
    ) {
        item(key = label) {
            ListItem(
                headlineContent = { Text(stringResource(label)) },
                supportingContent = summary?.let { res -> { Text(stringResource(res)) } },
                leadingContent = { Icon(painterResource(icon), contentDescription = null) },
                trailingContent = {
                    Icon(painterResource(R.drawable.ic_baseline_keyboard_arrow_right_24), contentDescription = null)
                },
                modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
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

    private inner class AboutMenuProvider : MenuProvider {
        override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
            menu.item(R.string.developer) { navigateWithAnim(SettingsRoute.Developer) }
            menu.item(R.string.about) { navigateWithAnim(SettingsRoute.About) }
        }

        override fun onMenuItemSelected(menuItem: MenuItem): Boolean = false
    }
}
