/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.BuildConfig
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsDivider
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.InfoRow
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.Const
import ing.fuyaoskyrocket.keyboard.utils.formatDateTime
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim
import ing.fuyaoskyrocket.keyboard.utils.toast

class AboutFragment : ComposeFragment() {
    @Composable
    override fun Content() {
        FuyaoScreen {
            Column(
                modifier = Modifier.align(Alignment.CenterHorizontally)
                    .widthIn(max = 700.dp).fillMaxWidth()
                    .verticalScroll(rememberScrollState()).padding(16.dp)
            ) {
                SettingsGroup {
                    SettingsAction(
                        R.string.open_source_licenses,
                        stringResource(R.string.licenses_of_third_party_libraries)
                    ) { navigateWithAnim(SettingsRoute.License) }
                    SettingsDivider()
                    SettingsAction(R.string.license, Const.licenseSpdxId) { openLink(Const.licenseUrl) }
                }
                SectionHeader(stringResource(R.string.about_projects))
                SettingsGroup {
                    SettingsAction(R.string.about_librime, stringResource(R.string.about_librime_use)) {
                        openLink("https://github.com/rime/librime")
                    }
                    SettingsDivider()
                    SettingsAction(R.string.about_fcitx, stringResource(R.string.about_fcitx_use)) {
                        openLink(Const.upstreamRepo)
                    }
                    SettingsDivider()
                    SettingsAction(R.string.about_fuyaorime, stringResource(R.string.about_fuyaorime_use)) {
                        openLink("https://github.com/skyrocketingHong/FuyaoRime")
                    }
                    SettingsDivider()
                    SettingsAction(R.string.about_gboard, stringResource(R.string.about_gboard_use)) {
                        openLink("https://play.google.com/store/apps/details?id=com.google.android.inputmethod.latin")
                    }
                    SettingsDivider()
                    SettingsAction(R.string.about_richtap, stringResource(R.string.about_richtap_use)) {
                        openLink("https://github.com/RobertPiers/gkme-controller-mouse/blob/main/docs/richtap-hd-vibration.md")
                    }
                }
                SectionHeader(stringResource(R.string.version))
                SettingsGroup {
                    InfoRow(stringResource(R.string.current_version), Const.versionName)
                    SettingsDivider()
                    InfoRow(stringResource(R.string.build_git_hash), BuildConfig.BUILD_GIT_HASH, monospace = true)
                    SettingsDivider()
                    InfoRow(stringResource(R.string.build_time), formatDateTime(BuildConfig.BUILD_TIME))
                }
            }
        }
    }

    private fun openLink(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { requireContext().toast(it) }
    }
}
