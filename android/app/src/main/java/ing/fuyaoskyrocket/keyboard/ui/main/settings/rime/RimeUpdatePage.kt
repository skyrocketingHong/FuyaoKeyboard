/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.rime

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.rime.update.ui.UpdateScreen
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage

@Composable
internal fun KeyboardPage.RimeUpdatePage() {
    WithHeader(R.string.rime_updates) { UpdateScreen(viewModel()) }
}
