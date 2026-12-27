/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings.rime

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import androidx.compose.runtime.Composable
import ing.fuyaoskyrocket.keyboard.R
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeFilesScreen
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeFilesViewModel
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute

/** [SettingsRoute.RimeFiles]: one folder of the Rime user directory. */
@Composable
internal fun KeyboardPage.RimeFilesPage() {
    val route = route<SettingsRoute.RimeFiles>()

    val viewModel = viewModel { RimeFilesViewModel(route.path) }
    // Refresh only after a committed return, never on a cancelled preview.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.load() }
    val title = if (route.path.isEmpty()) stringResource(R.string.rime_config_files)
        else route.path.substringAfterLast('/')
    WithHeader(title) {
        val state by viewModel.state.collectAsStateWithLifecycle()
        RimeFilesScreen(
            state = state,
            path = route.path,
            onOpenDirectory = { path ->
                val folder = SettingsRoute.RimeFiles(path)
                val ancestor = path.isEmpty() || route.path.startsWith("$path/")
                if (path != route.path && (!ancestor || !popTo(folder))) navigate(folder)
            },
            onOpenFile = { navigate(SettingsRoute.RimeFile(it)) }
        )
    }
}
