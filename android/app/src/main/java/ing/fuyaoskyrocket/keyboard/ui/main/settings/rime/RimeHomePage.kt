/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings.rime

import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import androidx.compose.runtime.Composable
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeHomeScreen
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeViewModel
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute

/** [SettingsRoute.Rime]: installed Rime resources and maintenance. */
@Composable
internal fun KeyboardPage.RimeHomePage() {
    val viewModel = viewModel<RimeViewModel>(activity)

    WithHeader(R.string.rime_resources_title) {
        RimeHomeScreen(
            viewModel = viewModel,
            onOpenSchema = { navigate(SettingsRoute.RimeSchema(it)) },
            onUserDictionary = { navigate(SettingsRoute.RimeBackup) },
            onPhrases = { navigate(SettingsRoute.RimeFile("custom_phrase.txt")) },
            onOpenFiles = { navigate(SettingsRoute.RimeFiles()) },
            onBackup = { navigate(SettingsRoute.Backup(SettingsRoute.BackupSource.Rime)) },
            onOpenUpdates = { navigate(SettingsRoute.RimeUpdate) }
        )
    }
}
