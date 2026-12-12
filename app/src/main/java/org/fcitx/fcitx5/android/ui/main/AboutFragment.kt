/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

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
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.SettingsAction
import org.fcitx.fcitx5.android.data.prefs.SettingsDivider
import org.fcitx.fcitx5.android.data.prefs.SettingsGroup
import org.fcitx.fcitx5.android.ui.compose.ComposeFragment
import org.fcitx.fcitx5.android.ui.compose.FuyaoScreen
import org.fcitx.fcitx5.android.ui.compose.InfoRow
import org.fcitx.fcitx5.android.ui.compose.SectionHeader
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.Const
import org.fcitx.fcitx5.android.utils.formatDateTime
import org.fcitx.fcitx5.android.utils.navigateWithAnim
import org.fcitx.fcitx5.android.utils.toast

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
                    SettingsAction(R.string.source_code, "fcitx5-android") { openLink(Const.upstreamRepo) }
                    SettingsDivider()
                    SettingsAction(R.string.license, Const.licenseSpdxId) { openLink(Const.licenseUrl) }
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
