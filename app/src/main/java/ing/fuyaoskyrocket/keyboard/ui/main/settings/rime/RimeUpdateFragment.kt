/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings.rime

import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import ing.fuyaoskyrocket.keyboard.R
import androidx.fragment.app.viewModels
import ing.fuyaoskyrocket.keyboard.rime.update.ui.UpdateScreen
import ing.fuyaoskyrocket.keyboard.rime.update.ui.UpdateViewModel
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment

/** The route `RimeUpdate`: the sources of Rime config packages and their versions. */
class RimeUpdateFragment : ComposeFragment(R.string.rime_updates) {

    private val viewModel: UpdateViewModel by viewModels()

    private val zipLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importZip(uri)
    }

    private val directoryLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.importDirectory(uri)
    }

    @Composable
    override fun Content() {
        UpdateScreen(
            viewModel = viewModel,
            onPickZip = { zipLauncher.launch(ZIP_MIME_TYPES) },
            onPickDirectory = { directoryLauncher.launch(null) }
        )
    }

    private companion object {
        // archives are offered as any of these, depending on the provider
        val ZIP_MIME_TYPES = arrayOf(
            "application/zip",
            "application/x-zip-compressed",
            "application/octet-stream"
        )
    }
}
