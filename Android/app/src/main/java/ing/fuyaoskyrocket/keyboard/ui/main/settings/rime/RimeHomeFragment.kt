/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings.rime

import androidx.compose.runtime.Composable
import ing.fuyaoskyrocket.keyboard.R
import androidx.fragment.app.activityViewModels
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeHomeScreen
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeViewModel
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim

/** [SettingsRoute.Rime]: the Rime home screen. */
class RimeHomeFragment : ComposeFragment(R.string.rime_title) {

    private val viewModel: RimeViewModel by activityViewModels()

    @Composable
    override fun Content() {
        RimeHomeScreen(
            viewModel = viewModel,
            onOpenSchema = { navigateWithAnim(SettingsRoute.RimeSchema(it)) },
            onOpenFiles = { navigateWithAnim(SettingsRoute.RimeFiles()) },
            onBackup = { navigateWithAnim(SettingsRoute.Backup(SettingsRoute.BackupSource.Rime)) },
            onOpenUpdates = { navigateWithAnim(SettingsRoute.RimeUpdate) }
        )
    }
}
