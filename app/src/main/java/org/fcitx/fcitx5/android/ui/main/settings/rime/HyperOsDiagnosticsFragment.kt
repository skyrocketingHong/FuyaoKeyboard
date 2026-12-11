/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings.rime

import androidx.compose.runtime.Composable
import org.fcitx.fcitx5.android.rime.ui.HyperOsDiagnosticsScreen
import org.fcitx.fcitx5.android.ui.compose.ComposeFragment

/** The route `HyperOsDiagnostics`: what the device offers to the HyperOS skin. */
class HyperOsDiagnosticsFragment : ComposeFragment() {

    @Composable
    override fun Content() = HyperOsDiagnosticsScreen()
}
