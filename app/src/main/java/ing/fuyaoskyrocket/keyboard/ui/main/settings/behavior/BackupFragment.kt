// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.fragment.app.activityViewModels
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.BackupPart
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute.BackupSource
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.lazyRoute
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim

class BackupFragment : ComposeFragment(R.string.portable_title) {
    private val route by lazyRoute<SettingsRoute.Backup>()
    private val model by activityViewModels<UserDataViewModel>()

    @Composable override fun Content() {
        var initialized by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (model.state.value == null && (!initialized || model.catalog.value == null)) {
                model.firstInstall = false
                model.refresh(route.source.parts)
            }
            initialized = true
        }
        BackupPage(model, navigate = { navigateWithAnim(it) })
    }
}

internal val BackupSource.parts: Set<BackupPart> get() = when (this) {
    BackupSource.All -> BackupPart.entries.toSet()
    BackupSource.Input -> BackupPart.personal + BackupPart.TextModel
    BackupSource.Voice -> setOf(BackupPart.Speech, BackupPart.Npu)
    BackupSource.Rime -> BackupPart.rime
    BackupSource.Theme -> setOf(BackupPart.Themes)
}
