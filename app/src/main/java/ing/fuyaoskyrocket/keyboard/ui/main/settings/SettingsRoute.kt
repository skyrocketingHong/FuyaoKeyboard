/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings

import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.PhrasesFragment

import ing.fuyaoskyrocket.keyboard.rime.backup.RimeBackupFragment

import android.os.Parcelable
import androidx.navigation.NavController
import androidx.navigation.createGraph
import androidx.navigation.fragment.fragment
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable
import ing.fuyaoskyrocket.keyboard.ui.main.DeveloperFragment
import ing.fuyaoskyrocket.keyboard.ui.main.ModelLogFragment
import ing.fuyaoskyrocket.keyboard.ui.main.MainFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.AdvancedSettingsFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.ClipboardSettingsFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.TypingSettingsFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.InputModelFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.LearningTransferFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.PersonalDictionaryFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.FeedbackSettingsFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.KeyboardSettingsFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.VoiceSettingsFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.VoiceModelsFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.VoiceDiagnosticsFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.SymbolSettingsFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.rime.HyperOsDiagnosticsFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.rime.RimeFileEditorFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.rime.RimeFilesFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.rime.RimeHomeFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.rime.RimeSchemaFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.rime.RimeUpdateFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.ThemeListFragment

@Parcelize
sealed class SettingsRoute : Parcelable {

    /* ========== Index ========== */

    @Serializable
    data object Index : SettingsRoute()

    /* ========== Android ========== */

    @Serializable
    data object ClassicThemes : SettingsRoute()

    @Serializable
    data object VirtualKeyboard : SettingsRoute()

    @Serializable
    data object Feedback : SettingsRoute()

    @Serializable
    data object Typing : SettingsRoute()

    @Serializable
    data object InputModel : SettingsRoute()

    @Serializable
    data object PersonalDictionary : SettingsRoute()

    @Serializable
    data object Voice : SettingsRoute()

    @Serializable
    data object VoiceDiagnostics : SettingsRoute()

    @Serializable
    data object VoiceModels : SettingsRoute()

    @Serializable
    data object Clipboard : SettingsRoute()

    @Serializable
    data class Phrases(val add: Boolean = false, val editKey: String? = null) : SettingsRoute()

    @Serializable
    data object Symbol : SettingsRoute()

    @Serializable
    data class Backup(val source: BackupSource = BackupSource.All) : SettingsRoute()

    enum class BackupSource { All, Input, Voice, Rime, Theme }

    @Serializable
    data object LearningTransfer : SettingsRoute()

    @Serializable
    data object Advanced : SettingsRoute()

    @Serializable
    data object Developer : SettingsRoute()

    @Serializable
    data class ModelLog(val source: String = "Model") : SettingsRoute()

    /* ========== Rime ========== */

    @Serializable
    data object Rime : SettingsRoute()

    @Serializable
    data object RimeBackup : SettingsRoute()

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

            /* ========== Index ========== */

            fragment<MainFragment, Index> {}

            /* ========== Android ========== */

            fragment<ThemeListFragment, ClassicThemes> {}
            fragment<KeyboardSettingsFragment, VirtualKeyboard> {}
            fragment<FeedbackSettingsFragment, Feedback> {}
            fragment<TypingSettingsFragment, Typing> {}
            fragment<InputModelFragment, InputModel> {}
            fragment<PersonalDictionaryFragment, PersonalDictionary> {}
            fragment<VoiceSettingsFragment, Voice> {}
            fragment<VoiceModelsFragment, VoiceModels> {}
            fragment<VoiceDiagnosticsFragment, VoiceDiagnostics> {}
            fragment<ClipboardSettingsFragment, Clipboard> {}
            fragment<PhrasesFragment, Phrases> {}
            fragment<SymbolSettingsFragment, Symbol> {}
            fragment<ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.BackupFragment, Backup> {}
            fragment<LearningTransferFragment, LearningTransfer> {}
            fragment<AdvancedSettingsFragment, Advanced> {}
            fragment<DeveloperFragment, Developer> {}
            fragment<ModelLogFragment, ModelLog> {}

            /* ========== Rime ========== */

            fragment<RimeHomeFragment, Rime> {}
            fragment<RimeBackupFragment, RimeBackup> {}
            fragment<RimeSchemaFragment, RimeSchema> {}
            fragment<RimeFilesFragment, RimeFiles> {}
            fragment<RimeFileEditorFragment, RimeFile> {}
            fragment<RimeUpdateFragment, RimeUpdate> {}
            fragment<HyperOsDiagnosticsFragment, HyperOsDiagnostics> {}
        }
    }
}
