/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings.rime

import androidx.compose.runtime.Composable
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.rime.ui.HyperOsDiagnosticsScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment

/** The route `HyperOsDiagnostics`: what the device offers to the HyperOS skin. */
class HyperOsDiagnosticsFragment : ComposeFragment(R.string.rime_hyperos_diagnostics) {

    @Composable
    override fun Content() = HyperOsDiagnosticsScreen()
}
