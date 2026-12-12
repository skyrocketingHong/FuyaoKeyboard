/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.ui

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.rime.RimeFiles
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.ProgressRow
import ing.fuyaoskyrocket.keyboard.utils.formatDateTime

/** The content of one folder of the Rime user directory. */
class RimeFilesViewModel(val path: String) : ViewModel() {

    /** A file or a folder; a text file is the only kind the editor can open. */
    class Entry(val info: RimeFiles.Entry, val isText: Boolean)

    sealed interface State {
        data object Loading : State
        data class Ready(val entries: List<Entry>) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Loading)
    val state: StateFlow<State> = _state.asStateFlow()

    private var loadJob: Job? = null

    /** Reads the folder again; the previous list stays until the new one has been read. */
    fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (_state.value !is State.Ready) _state.value = State.Loading
            runSafely {
                withContext(Dispatchers.IO) {
                    val files = RimeRepository.files
                    files.list(path).map {
                        Entry(it, isText = !it.isDirectory && files.isTextFile(it.relativePath))
                    }
                }
            }.onSuccess { _state.value = State.Ready(it) }
                .onFailure { _state.value = State.Failed(failureReason(it)) }
        }
    }
}

/** A folder of the Rime user directory: its path and what it contains. */
@Composable
fun RimeFilesScreen(
    state: RimeFilesViewModel.State,
    path: String,
    onOpenDirectory: (String) -> Unit,
    onOpenFile: (String) -> Unit,
) {
    FuyaoScreen {
        Column(modifier = Modifier.fillMaxSize()) {
            Breadcrumb(path, onOpenDirectory)
            HorizontalDivider()
            when (val current = state) {
                RimeFilesViewModel.State.Loading -> ProgressRow(stringResource(R.string.rime_loading))
                is RimeFilesViewModel.State.Failed -> NoteText(
                    stringResource(R.string.rime_files_failed, current.message)
                )

                is RimeFilesViewModel.State.Ready -> if (current.entries.isEmpty()) {
                    NoteText(stringResource(R.string.rime_files_empty))
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(current.entries, key = { it.info.relativePath }) { entry ->
                            FileRow(entry, onOpenDirectory, onOpenFile)
                        }
                    }
                }
            }
        }
    }
}

/** The folders from the user directory down to [path]; every crumb but the last one opens its folder. */
@Composable
private fun Breadcrumb(path: String, onOpenDirectory: (String) -> Unit) {
    val segments = path.split('/').filter { it.isNotEmpty() }
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 16.dp, top = 4.dp)
    ) {
        Crumb(
            label = stringResource(R.string.rime_user_directory),
            path = "",
            current = segments.isEmpty(),
            onOpenDirectory = onOpenDirectory
        )
        segments.forEachIndexed { index, segment ->
            Text(
                text = "›",
                modifier = Modifier.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Crumb(
                label = segment,
                path = segments.subList(0, index + 1).joinToString("/"),
                current = index == segments.lastIndex,
                onOpenDirectory = onOpenDirectory
            )
        }
    }
}

@Composable
private fun Crumb(label: String, path: String, current: Boolean, onOpenDirectory: (String) -> Unit) {
    val open: () -> Unit = { onOpenDirectory(path) }
    Text(
        text = label,
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .then(
                if (current) Modifier
                else Modifier.clickable(onClickLabel = stringResource(R.string.rime_open_folder, label), onClick = open)
            )
            .padding(horizontal = 8.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = if (current) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary
    )
}

/** A folder opens in place, a text file opens in the editor, and any other file is shown disabled. */
@Composable
private fun FileRow(
    entry: RimeFilesViewModel.Entry,
    onOpenDirectory: (String) -> Unit,
    onOpenFile: (String) -> Unit,
) {
    val info = entry.info
    val openable = info.isDirectory || entry.isText
    val context = LocalContext.current
    // a folder has no secondary line
    val details = if (info.isDirectory) null else remember(info.size, info.lastModified) {
        Formatter.formatShortFileSize(context, info.size) + " · " + formatDateTime(info.lastModified)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (openable) 1f else 0.38f)
            .clickable(
                enabled = openable,
                onClickLabel = stringResource(
                    if (info.isDirectory) R.string.rime_open_folder else R.string.rime_open_file, info.name
                )
            ) {
                if (info.isDirectory) onOpenDirectory(info.relativePath) else onOpenFile(info.relativePath)
            }
            .padding(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = info.name, style = MaterialTheme.typography.bodyLarge)
            if (details != null) {
                Text(
                    text = details,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (info.isDirectory) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
