/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main.settings.rime

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.rime.update.ui.UpdateScreen
import ing.fuyaoskyrocket.keyboard.rime.update.ui.UpdateViewModel
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import top.yukonga.miuix.kmp.window.WindowDialog

/** The route `RimeUpdate`: the sources of Rime config packages and their versions. */
class RimeUpdateFragment : ComposeFragment(R.string.rime_updates) {

    private val viewModel: UpdateViewModel by viewModels()

    @Composable
    override fun Content() {
        val state by viewModel.state.collectAsStateWithLifecycle()
        var pending by rememberSaveable { mutableStateOf<Uri?>(null) }
        var folder by rememberSaveable { mutableStateOf(false) }
        val zipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            folder = false
            pending = uri
        }
        val directoryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            folder = true
            pending = uri
        }
        UpdateScreen(
            viewModel = viewModel,
            onPickZip = { zipLauncher.launch(ZIP_MIME_TYPES) },
            onPickDirectory = { directoryLauncher.launch(null) }
        )
        val action = stringResource(if (folder) R.string.rime_import_directory else R.string.rime_import_zip)
        WindowDialog(show = pending != null, title = action, onDismissRequest = { pending = null },
            summary = stringResource(R.string.rime_replace_warning)) {
            DialogButtons(action, !state.isInProgress, { pending = null }, destructive = true) {
                pending?.let { if (folder) viewModel.importDirectory(it) else viewModel.importZip(it) }
                pending = null
            }
        }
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
