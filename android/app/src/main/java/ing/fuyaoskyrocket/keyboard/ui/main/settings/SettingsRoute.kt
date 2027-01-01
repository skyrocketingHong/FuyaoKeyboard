/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings

import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.PhrasesPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.BackupSettingsPage
import ing.fuyaoskyrocket.keyboard.rime.backup.RimeBackupPage

import android.os.Parcelable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import ing.fuyaoskyrocket.keyboard.profiles.AddProfilePage
import ing.fuyaoskyrocket.keyboard.profiles.SwitchingPage
import ing.fuyaoskyrocket.keyboard.profiles.FuzzyPage
import ing.fuyaoskyrocket.keyboard.profiles.ProfilePage
import ing.fuyaoskyrocket.keyboard.profiles.ProfilesPage
import ing.fuyaoskyrocket.keyboard.ui.main.MainActivity
import ing.fuyaoskyrocket.ui.app.SettingsPages
import ing.fuyaoskyrocket.ui.app.fuyaoPage
import kotlin.reflect.KClass
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable
import ing.fuyaoskyrocket.keyboard.ui.main.DeveloperPage
import ing.fuyaoskyrocket.keyboard.ui.main.ModelLogPage
import ing.fuyaoskyrocket.keyboard.ui.main.LogPage
import ing.fuyaoskyrocket.keyboard.ui.main.MainPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.AdvancedSettingsPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.ClipboardSettingsPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.TypingSettingsPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.InputModelPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.PersonalModelsPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.LearningTransferPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.NativeDictionaryPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.DictionaryResourcePage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.FeedbackSettingsPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.KeyboardSettingsPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.VoiceSettingsPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.VoiceModelsPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.VoiceDiagnosticsPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior.SymbolSettingsPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.rime.HyperOsDiagnosticsPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.rime.RimeFileEditorPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.rime.RimeFilesPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.rime.RimeHomePage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.rime.RimeSchemaPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.rime.RimeUpdatePage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.ThemeListPage

@Parcelize
sealed class SettingsRoute : Parcelable {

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
    data object Profiles : SettingsRoute()

    @Serializable
    data object AddProfile : SettingsRoute()

    @Serializable
    data object Switching : SettingsRoute()

    @Serializable
    data class Profile(val id: String) : SettingsRoute()

    @Serializable
    data class Fuzzy(val id: String) : SettingsRoute()

    @Serializable
    data object InputModel : SettingsRoute()

    @Serializable
    data object PersonalModels : SettingsRoute()

    @Serializable
    data class NativeDictionary(val method: String = "pinyin") : SettingsRoute()

    @Serializable
    data class DictionaryResource(val method: String, val id: String) : SettingsRoute()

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

    enum class BackupSource { All, Input, Voice, Rime, Theme, Native }

    @Serializable
    data object LearningTransfer : SettingsRoute()

    @Serializable
    data object Advanced : SettingsRoute()

    @Serializable
    data object Developer : SettingsRoute()

    @Serializable
    data class Log(val live: Boolean) : SettingsRoute()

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
        const val Index = "keyboard"
    }
}

internal fun NavGraphBuilder.keyboardPages(
    activity: MainActivity,
    controller: NavHostController,
    shared: SettingsPages,
) {
    shared.install(this)
    fuyaoPage(SettingsRoute.Index) { entry ->
        remember(entry) { KeyboardPage(activity, controller, entry) }.MainPage(shared.rows(entry))
    }
    fun detail(route: KClass<out SettingsRoute>, content: @Composable KeyboardPage.() -> Unit) {
        fuyaoPage(route) { entry ->
            remember(entry) { KeyboardPage(activity, controller, entry) }.content()
        }
    }
    detail(SettingsRoute.ClassicThemes::class) { ThemeListPage() }
    detail(SettingsRoute.VirtualKeyboard::class) { KeyboardSettingsPage() }
    detail(SettingsRoute.Feedback::class) { FeedbackSettingsPage() }
    detail(SettingsRoute.Typing::class) { TypingSettingsPage() }
    detail(SettingsRoute.Profiles::class) { ProfilesPage() }
    detail(SettingsRoute.AddProfile::class) { AddProfilePage() }
    detail(SettingsRoute.Switching::class) { SwitchingPage() }
    detail(SettingsRoute.Profile::class) { ProfilePage() }
    detail(SettingsRoute.Fuzzy::class) { FuzzyPage() }
    detail(SettingsRoute.InputModel::class) { InputModelPage() }
    detail(SettingsRoute.PersonalModels::class) { PersonalModelsPage() }
    detail(SettingsRoute.NativeDictionary::class) { NativeDictionaryPage() }
    detail(SettingsRoute.DictionaryResource::class) { DictionaryResourcePage() }
    detail(SettingsRoute.Voice::class) { VoiceSettingsPage() }
    detail(SettingsRoute.VoiceModels::class) { VoiceModelsPage() }
    detail(SettingsRoute.VoiceDiagnostics::class) { VoiceDiagnosticsPage() }
    detail(SettingsRoute.Clipboard::class) { ClipboardSettingsPage() }
    detail(SettingsRoute.Phrases::class) { PhrasesPage() }
    detail(SettingsRoute.Symbol::class) { SymbolSettingsPage() }
    detail(SettingsRoute.Backup::class) { BackupSettingsPage() }
    detail(SettingsRoute.LearningTransfer::class) { LearningTransferPage() }
    detail(SettingsRoute.Advanced::class) { AdvancedSettingsPage() }
    detail(SettingsRoute.Developer::class) { DeveloperPage() }
    detail(SettingsRoute.Log::class) { LogPage() }
    detail(SettingsRoute.ModelLog::class) { ModelLogPage() }
    detail(SettingsRoute.Rime::class) { RimeHomePage() }
    detail(SettingsRoute.RimeBackup::class) { RimeBackupPage() }
    detail(SettingsRoute.RimeSchema::class) { RimeSchemaPage() }
    detail(SettingsRoute.RimeFiles::class) { RimeFilesPage() }
    detail(SettingsRoute.RimeFile::class) { RimeFileEditorPage() }
    detail(SettingsRoute.RimeUpdate::class) { RimeUpdatePage() }
    detail(SettingsRoute.HyperOsDiagnostics::class) { HyperOsDiagnosticsPage() }
}
