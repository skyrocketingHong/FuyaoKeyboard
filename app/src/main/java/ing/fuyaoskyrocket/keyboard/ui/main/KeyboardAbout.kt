/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.mikepenz.aboutlibraries.Libs
import ing.fuyaoskyrocket.keyboard.BuildConfig
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.GboardProSpec
import ing.fuyaoskyrocket.keyboard.utils.Const
import ing.fuyaoskyrocket.keyboard.utils.formatDateTime
import ing.fuyaoskyrocket.ui.R as UiR
import ing.fuyaoskyrocket.ui.app.About
import ing.fuyaoskyrocket.ui.app.AppRow
import ing.fuyaoskyrocket.ui.app.Credit
import ing.fuyaoskyrocket.ui.app.LibraryNotice
import ing.fuyaoskyrocket.ui.app.License

@Composable
internal fun keyboardAbout(): About {
    val resources = LocalContext.current.resources
    val app = stringResource(R.string.app_name)
    val project = stringResource(UiR.string.fuyao_project_license)
    val native = stringResource(R.string.library_native)
    val thirdParty = stringResource(R.string.library_third_party)
    val buildTime = remember(resources.configuration.locales) { formatDateTime(BuildConfig.BUILD_TIME) }
    @Composable
    fun reference(name: Int, description: Int, url: String, version: String? = null): Credit {
        val summary = listOfNotNull(version, stringResource(description)).joinToString("\n")
        return Credit(stringResource(name), summary, url)
    }
    return About(
        description = stringResource(R.string.keyboard_about_description),
        author = "扶摇skyrocketing",
        version = BuildConfig.MARKETING_VERSION,
        projectUrl = "https://github.com/skyrocketingHong/FuyaoKeyboard",
        features = listOf(
            AppRow.Info("rime", stringResource(R.string.rime_title), stringResource(R.string.settings_rime_summary)),
            AppRow.Info("voice", stringResource(R.string.voice_input_title), stringResource(R.string.about_offline_voice)),
        ),
        usage = listOf(AppRow.Info("languages", stringResource(R.string.settings_app_language),
            stringResource(R.string.about_input_languages))),
        buildInfo = listOf(
            AppRow.Info("commit", stringResource(R.string.build_git_hash), BuildConfig.BUILD_GIT_HASH, true),
            AppRow.Info("date", stringResource(R.string.build_time), buildTime, true),
        ),
        credits = listOf(
            reference(R.string.about_librime, R.string.about_librime_use, "https://github.com/rime/librime", "1.16.1"),
            reference(R.string.about_fcitx, R.string.about_fcitx_use, Const.upstreamRepo, "0f4ef1d5"),
            reference(R.string.about_fuyaorime, R.string.about_fuyaorime_use, "https://github.com/skyrocketingHong/FuyaoRime"),
            reference(R.string.keyboard_skin_material, R.string.about_gboard_pro_use,
                "https://github.com/smartworldarafath/Gboard_Pro/tree/${GboardProSpec.REVISION}",
                "${GboardProSpec.REVISION.take(8)}  GPL-3.0"),
            reference(R.string.about_gboard, R.string.about_gboard_use,
                "https://play.google.com/store/apps/details?id=com.google.android.inputmethod.latin", "18.8.3"),
            reference(R.string.about_miuix, R.string.about_miuix_use,
                "https://github.com/compose-miuix-ui/miuix", BuildConfig.MIUIX_VERSION),
            reference(R.string.about_richtap, R.string.about_richtap_use,
                "https://github.com/RobertPiers/gkme-controller-mouse/blob/main/docs/richtap-hd-vibration.md"),
        ),
        licenses = ing.fuyaoskyrocket.ui.alwave.alWaveLicenses + listOf(
            License("SenseVoice", "FunASR", "voice/licenses/FunASR.txt"),
            License("ONNX Runtime", "MIT", "voice/licenses/ONNX-Runtime.txt"),
            License("ONNX Runtime", "NOTICE", "voice/licenses/ONNX-Notices.txt"),
            License("Silero VAD", "MIT", "voice/licenses/Silero.txt"),
            License("sherpa-onnx", "Apache-2.0", "voice/licenses/sherpa-onnx.txt"),
        ),
        loadLibraries = {
            val json = resources.openRawResource(R.raw.aboutlibraries).bufferedReader().use { it.readText() }
            val entries = Libs.Builder().withJson(json).build().libraries
            listOf(LibraryNotice(app, project, licenses = mapOf(Const.licenseSpdxId to Const.licenseUrl))) +
                entries.sortedWith(compareBy({ it.tag != "native" }, { it.uniqueId.lowercase() })).map { entry ->
                    LibraryNotice(entry.uniqueId, if (entry.tag == "native") native else thirdParty,
                        entry.artifactVersion, entry.licenses.associate { (it.spdxId ?: it.name) to it.url })
                }
        },
    )
}
