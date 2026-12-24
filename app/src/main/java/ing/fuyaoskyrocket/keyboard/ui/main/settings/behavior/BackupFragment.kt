// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.viewModels
import ing.fuyaoskyrocket.keyboard.utils.lazyRoute
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute.BackupSource
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.BackupPart
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScreen
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim
import ing.fuyaoskyrocket.ui.component.FuyaoSettingsGroup

class BackupFragment : ComposeFragment(R.string.portable_title) {
    private val route by lazyRoute<SettingsRoute.Backup>()
    private val model by viewModels<UserDataViewModel>()

    @Composable override fun Content() {
        SettingsScreen(privateContent = true) {
            BackupActions(model, route.source)
            FuyaoSettingsGroup(stringResource(R.string.rime_backup_title)) {
                ing.fuyaoskyrocket.keyboard.data.prefs.SettingsDestination(R.string.rime_backup_title) {
                    navigateWithAnim(SettingsRoute.RimeBackup)
                }
            }
        }
    }
}

@Composable
internal fun BackupActions(
    model: UserDataViewModel, source: BackupSource = BackupSource.All,
    firstInstall: Boolean = false, enabled: Boolean = true
) {
    val state by model.state.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) model.inspect(it)
    }
    val free = state == null && enabled
    FuyaoSettingsGroup(stringResource(R.string.portable_title)) {
        if (!firstInstall) {
            SettingsAction(R.string.export_user_data, free) { model.options(source.parts) }
        }
        SettingsAction(if (firstInstall) R.string.portable_first else R.string.import_user_data, free) {
            model.firstInstall = firstInstall
            picker.launch(arrayOf("*/*"))
        }
    }
    UserDataDialog(state, model)
}

internal val BackupSource.parts: Set<BackupPart> get() = when (this) {
    BackupSource.All -> BackupPart.entries.toSet()
    BackupSource.Input -> BackupPart.personal + BackupPart.TextModel
    BackupSource.Voice -> setOf(BackupPart.Speech, BackupPart.Npu)
    BackupSource.Rime -> BackupPart.rime
    BackupSource.Theme -> setOf(BackupPart.Themes)
}
