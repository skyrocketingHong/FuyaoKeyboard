/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings

import android.os.Parcelable
import androidx.navigation.NavController
import androidx.navigation.createGraph
import androidx.navigation.fragment.fragment
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.AboutFragment
import org.fcitx.fcitx5.android.ui.main.DeveloperFragment
import org.fcitx.fcitx5.android.ui.main.LicensesFragment
import org.fcitx.fcitx5.android.ui.main.MainFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.AdvancedSettingsFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.CandidatesSettingsFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.ClipboardSettingsFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.KeyboardSettingsFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.SymbolSettingsFragment
import org.fcitx.fcitx5.android.ui.main.settings.rime.HyperOsDiagnosticsFragment
import org.fcitx.fcitx5.android.ui.main.settings.rime.RimeFileEditorFragment
import org.fcitx.fcitx5.android.ui.main.settings.rime.RimeFilesFragment
import org.fcitx.fcitx5.android.ui.main.settings.rime.RimeHomeFragment
import org.fcitx.fcitx5.android.ui.main.settings.rime.RimeSchemaFragment
import org.fcitx.fcitx5.android.ui.main.settings.rime.RimeUpdateFragment
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeFragment
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeListFragment

@Parcelize
sealed class SettingsRoute : Parcelable {

    /* ========== Index ========== */

    @Serializable
    data object Index : SettingsRoute()

    /* ========== Android ========== */

    @Serializable
    data object Theme : SettingsRoute()

    @Serializable
    data object ClassicThemes : SettingsRoute()

    @Serializable
    data object VirtualKeyboard : SettingsRoute()

    @Serializable
    data object CandidatesWindow : SettingsRoute()

    @Serializable
    data object Clipboard : SettingsRoute()

    @Serializable
    data object Symbol : SettingsRoute()

    @Serializable
    data object Advanced : SettingsRoute()

    @Serializable
    data object Developer : SettingsRoute()

    @Serializable
    data object License : SettingsRoute()

    @Serializable
    data object About : SettingsRoute()

    /* ========== Rime ========== */

    @Serializable
    data object Rime : SettingsRoute()

    @Serializable
    data class RimeSchema(val schemaId: String) : SettingsRoute()

    /** A folder of the Rime user directory; [path] is relative to it, empty for its root. */
    @Serializable
    data class RimeFiles(val path: String = "") : SettingsRoute()

    /** A text file of the Rime user directory, by its path relative to it. */
    @Serializable
    data class RimeFile(val path: String) : SettingsRoute()

    @Serializable
    data object RimeUpdate : SettingsRoute()

    @Serializable
    data object HyperOsDiagnostics : SettingsRoute()

    companion object {
        fun createGraph(controller: NavController) = controller.createGraph(Index) {
            val ctx = controller.context

            /* ========== Index ========== */

            fragment<MainFragment, Index> {
                label = ctx.getString(R.string.app_name)
            }

            /* ========== Android ========== */

            fragment<ThemeFragment, Theme> {
                label = ctx.getString(R.string.theme)
            }
            fragment<ThemeListFragment, ClassicThemes> {
                label = ctx.getString(R.string.keyboard_skin_classic_themes)
            }
            fragment<KeyboardSettingsFragment, VirtualKeyboard> {
                label = ctx.getString(R.string.virtual_keyboard)
            }
            fragment<CandidatesSettingsFragment, CandidatesWindow> {
                label = ctx.getString(R.string.candidates_window)
            }
            fragment<ClipboardSettingsFragment, Clipboard> {
                label = ctx.getString(R.string.clipboard)
            }
            fragment<SymbolSettingsFragment, Symbol> {
                label = ctx.getString(R.string.emoji_and_symbols)
            }
            fragment<AdvancedSettingsFragment, Advanced> {
                label = ctx.getString(R.string.advanced)
            }
            fragment<DeveloperFragment, Developer> {
                label = ctx.getString(R.string.developer)
            }
            fragment<LicensesFragment, License> {
                label = ctx.getString(R.string.license)
            }
            fragment<AboutFragment, About> {
                label = ctx.getString(R.string.about)
            }

            /* ========== Rime ========== */

            fragment<RimeHomeFragment, Rime> {
                label = ctx.getString(R.string.rime_title)
            }
            fragment<RimeSchemaFragment, RimeSchema> {
                label = ctx.getString(R.string.rime_schema)
            }
            fragment<RimeFilesFragment, RimeFiles> {
                label = ctx.getString(R.string.rime_config_files)
            }
            fragment<RimeFileEditorFragment, RimeFile> {
                label = ctx.getString(R.string.rime_edit_file)
            }
            fragment<RimeUpdateFragment, RimeUpdate> {
                label = ctx.getString(R.string.rime_updates)
            }
            fragment<HyperOsDiagnosticsFragment, HyperOsDiagnostics> {
                label = ctx.getString(R.string.rime_hyperos_diagnostics)
            }
        }
    }
}
