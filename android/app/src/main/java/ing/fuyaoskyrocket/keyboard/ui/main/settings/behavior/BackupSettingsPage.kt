// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.BackupPart
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute.BackupSource
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute

@Composable
internal fun KeyboardPage.BackupSettingsPage() {
    val route = route<SettingsRoute.Backup>()
    val model = viewModel<UserDataViewModel>(activity)

    WithHeader(R.string.portable_title) {
        var initialized by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (model.state.value == null && (!initialized || model.catalog.value == null)) {
                model.firstInstall = false
                model.refresh(route.source.parts)
            }
            initialized = true
        }
        BackupPage(model, navigate = { navigate(it) })
    }
}

internal val BackupSource.parts: Set<BackupPart> get() = when (this) {
    BackupSource.All -> BackupPart.defaults
    BackupSource.Input -> setOf(BackupPart.TextModel, BackupPart.PersonalModels)
    BackupSource.Native -> BackupPart.resources + BackupPart.languages.keys
    BackupSource.Voice -> setOf(BackupPart.Speech, BackupPart.Npu)
    BackupSource.Rime -> setOf(BackupPart.Schemas, BackupPart.Removed)
    BackupSource.Theme -> setOf(BackupPart.Themes)
}
