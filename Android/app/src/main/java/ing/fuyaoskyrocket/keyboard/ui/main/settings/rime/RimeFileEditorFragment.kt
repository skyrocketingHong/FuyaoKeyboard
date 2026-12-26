/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings.rime

import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.fragment.findNavController
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeFileEditorScreen
import ing.fuyaoskyrocket.keyboard.rime.ui.RimeFileEditorViewModel
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.lazyRoute
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * [SettingsRoute.RimeFile]: the editor for one text file. The toolbar shows the file name.
 * Navigating back with unsaved changes asks first.
 */
class RimeFileEditorFragment : ComposeFragment(R.string.rime_edit_file) {

    private val route by lazyRoute<SettingsRoute.RimeFile>()

    private val viewModel: RimeFileEditorViewModel by viewModels {
        viewModelFactory { initializer { RimeFileEditorViewModel(route.path) } }
    }

    /** The user navigated back with unsaved changes; it opens the confirmation. */
    private val discardRequested = MutableStateFlow(false)

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            discardRequested.value = true
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // back is intercepted only while the text differs from the file
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.state.collectLatest { state ->
                snapshotFlow { state.modified }.collect { modified ->
                    backCallback.isEnabled = modified
                    if (!modified) discardRequested.value = false
                }
            }
        }
    }

    @Composable
    override fun pageTitle() = route.path.substringAfterLast('/')

    @Composable
    override fun Content() {
        val state by viewModel.state.collectAsStateWithLifecycle()
        val confirmDiscard by discardRequested.collectAsStateWithLifecycle()
        RimeFileEditorScreen(
            state = state,
            discardRequested = confirmDiscard,
            onSave = viewModel::save,
            onDiscard = {
                discardRequested.value = false
                viewModel.discardChanges()
                findNavController().popBackStack()
            },
            onKeepEditing = { discardRequested.value = false },
            messages = viewModel.messages
        )
    }
}
