/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import ing.fuyaoskyrocket.keyboard.BuildConfig
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.data.theme.GboardProSpec
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScreen
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.Const
import ing.fuyaoskyrocket.keyboard.utils.formatDateTime
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim
import ing.fuyaoskyrocket.keyboard.utils.toast
import top.yukonga.miuix.kmp.basic.BasicComponent

class AboutFragment : ComposeFragment(R.string.about) {
    @Composable
    override fun Content() {
        SettingsScreen {
            SettingsGroup {
                SettingsAction(
                    R.string.open_source_licenses,
                    stringResource(R.string.licenses_of_third_party_libraries)
                ) { navigateWithAnim(SettingsRoute.License) }
                SettingsAction(R.string.license, Const.licenseSpdxId) { openLink(Const.licenseUrl) }
            }
            SectionHeader(stringResource(R.string.about_projects))
            SettingsGroup {
                Project(R.string.about_librime, R.string.about_librime_use, "1.16.1",
                    "https://github.com/rime/librime")
                Project(R.string.about_fcitx, R.string.about_fcitx_use, "0f4ef1d5", Const.upstreamRepo)
                Project(R.string.about_fuyaorime, R.string.about_fuyaorime_use,
                    url = "https://github.com/skyrocketingHong/FuyaoRime")
                Project(R.string.keyboard_skin_material, R.string.about_gboard_pro_use,
                    "${GboardProSpec.REVISION.take(8)}  GPL-3.0",
                    "https://github.com/smartworldarafath/Gboard_Pro/tree/${GboardProSpec.REVISION}")
                Project(R.string.about_gboard, R.string.about_gboard_use, "18.8.3",
                    "https://play.google.com/store/apps/details?id=com.google.android.inputmethod.latin")
                Project(R.string.about_miuix, R.string.about_miuix_use, BuildConfig.MIUIX_VERSION,
                    "https://github.com/compose-miuix-ui/miuix")
                Project(R.string.about_richtap, R.string.about_richtap_use,
                    url = "https://github.com/RobertPiers/gkme-controller-mouse/blob/main/docs/richtap-hd-vibration.md")
            }
            SectionHeader(stringResource(R.string.version))
            SettingsGroup {
                BasicComponent(title = stringResource(R.string.current_version), summary = Const.versionName)
                BasicComponent(title = stringResource(R.string.build_git_hash), summary = BuildConfig.BUILD_GIT_HASH)
                BasicComponent(title = stringResource(R.string.build_time), summary = formatDateTime(BuildConfig.BUILD_TIME))
            }
        }
    }

    @Composable
    private fun Project(title: Int, description: Int, version: String? = null, url: String) {
        val details = listOfNotNull(version, stringResource(description)).joinToString("\n")
        SettingsAction(title, details) { openLink(url) }
    }

    private fun openLink(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { requireContext().toast(it) }
    }
}
