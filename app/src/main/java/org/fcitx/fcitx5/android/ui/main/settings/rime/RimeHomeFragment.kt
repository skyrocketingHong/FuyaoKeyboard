/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings.rime

import androidx.compose.runtime.Composable
import androidx.fragment.app.activityViewModels
import org.fcitx.fcitx5.android.rime.ui.RimeHomeScreen
import org.fcitx.fcitx5.android.rime.ui.RimeViewModel
import org.fcitx.fcitx5.android.ui.compose.ComposeFragment
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.navigateWithAnim

/** [SettingsRoute.Rime]: the Rime home screen. */
class RimeHomeFragment : ComposeFragment() {

    private val viewModel: RimeViewModel by activityViewModels()

    @Composable
    override fun Content() {
        RimeHomeScreen(
            viewModel = viewModel,
            onOpenSchema = { navigateWithAnim(SettingsRoute.RimeSchema(it)) },
            onOpenFiles = { navigateWithAnim(SettingsRoute.RimeFiles()) },
            onOpenUpdates = { navigateWithAnim(SettingsRoute.RimeUpdate) },
            onOpenDiagnostics = { navigateWithAnim(SettingsRoute.HyperOsDiagnostics) }
        )
    }
}
