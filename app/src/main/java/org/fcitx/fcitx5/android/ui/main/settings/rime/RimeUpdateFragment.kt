/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings.rime

import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.fragment.app.viewModels
import org.fcitx.fcitx5.android.rime.update.ui.UpdateScreen
import org.fcitx.fcitx5.android.rime.update.ui.UpdateViewModel
import org.fcitx.fcitx5.android.ui.compose.ComposeFragment

/** The route `RimeUpdate`: the sources of Rime config packages and their versions. */
class RimeUpdateFragment : ComposeFragment() {

    private val viewModel: UpdateViewModel by viewModels()

    override val resizeForIme: Boolean = true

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
