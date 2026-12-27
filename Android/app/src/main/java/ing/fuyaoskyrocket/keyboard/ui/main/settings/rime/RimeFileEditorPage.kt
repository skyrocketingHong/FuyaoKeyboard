/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings.rime

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeFileEditorScreen
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeFileEditorViewModel
import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.ui.component.FuyaoBackHandler

/**
 * [SettingsRoute.RimeFile]: the editor for one text file. The toolbar shows the file name.
 * Navigating back with unsaved changes asks first.
 */
@Composable
internal fun KeyboardPage.RimeFileEditorPage() {
    val route = route<SettingsRoute.RimeFile>()
    val viewModel = viewModel { RimeFileEditorViewModel(route.path) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    var confirmDiscard by remember(state.modified) { mutableStateOf(false) }
    FuyaoBackHandler(state.modified && !confirmDiscard) { confirmDiscard = true }
    WithHeader(route.path.substringAfterLast('/')) {
        RimeFileEditorScreen(
            state = state,
            discardRequested = confirmDiscard,
            onSave = viewModel::save,
            onDiscard = {
                confirmDiscard = false
                viewModel.discardChanges()
                pop()
            },
            onKeepEditing = { confirmDiscard = false },
            messages = viewModel.messages
        )
    }
}
