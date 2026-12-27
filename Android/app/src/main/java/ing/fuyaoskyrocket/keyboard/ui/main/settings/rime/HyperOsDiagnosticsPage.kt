/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings.rime

import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import androidx.compose.runtime.Composable
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.rime.ui.HyperOsDiagnosticsScreen

/** The route `HyperOsDiagnostics`: what the device offers to the HyperOS skin. */
@Composable
internal fun KeyboardPage.HyperOsDiagnosticsPage() {
    WithHeader(R.string.rime_hyperos_diagnostics) { HyperOsDiagnosticsScreen() }
}
