/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings.rime

import androidx.compose.runtime.Composable
import ing.fuyaoskyrocket.keyboard.R
import androidx.compose.runtime.getValue
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeFilesScreen
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeFilesViewModel
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.lazyRoute
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim

/** [SettingsRoute.RimeFiles]: one folder of the Rime user directory. */
class RimeFilesFragment : ComposeFragment(R.string.rime_config_files) {

    private val route by lazyRoute<SettingsRoute.RimeFiles>()

    private val viewModel: RimeFilesViewModel by viewModels {
        viewModelFactory { initializer { RimeFilesViewModel(route.path) } }
    }

    /** Reads the folder again every time the screen shows: a file may have changed meanwhile. */
    override fun onResume() {
        super.onResume()
        viewModel.load()
    }

    @Composable
    override fun Content() {
        val state by viewModel.state.collectAsStateWithLifecycle()
        RimeFilesScreen(
            state = state,
            path = route.path,
            onOpenDirectory = { navigateWithAnim(SettingsRoute.RimeFiles(it)) },
            onOpenFile = { navigateWithAnim(SettingsRoute.RimeFile(it)) }
        )
    }
}
