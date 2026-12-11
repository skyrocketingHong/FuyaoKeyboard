/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings.rime

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import org.fcitx.fcitx5.android.rime.ui.RimeFilesScreen
import org.fcitx.fcitx5.android.rime.ui.RimeFilesViewModel
import org.fcitx.fcitx5.android.ui.compose.ComposeFragment
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.lazyRoute
import org.fcitx.fcitx5.android.utils.navigateWithAnim

/** [SettingsRoute.RimeFiles]: one folder of the Rime user directory. */
class RimeFilesFragment : ComposeFragment() {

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
