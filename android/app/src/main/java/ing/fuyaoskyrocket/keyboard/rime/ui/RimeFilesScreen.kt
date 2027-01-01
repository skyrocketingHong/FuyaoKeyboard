/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.ui

import ing.fuyaoskyrocket.ui.app.NavigationTitleSource
import ing.fuyaoskyrocket.ui.app.linkTitle
import ing.fuyaoskyrocket.ui.component.FuyaoText
import ing.fuyaoskyrocket.ui.component.FuyaoCard
import ing.fuyaoskyrocket.ui.AppUiTheme
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import ing.fuyaoskyrocket.ui.component.FuyaoIcon
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.rime.RimeFiles
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.ProgressRow
import ing.fuyaoskyrocket.keyboard.ui.compose.settingsScroll
import ing.fuyaoskyrocket.keyboard.utils.dateTimeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val list = rememberLazyListState()
    FuyaoScreen(scrollState = list) { insets ->
        LazyColumn(state = list, modifier = Modifier.fillMaxSize().settingsScroll(), contentPadding = insets, overscrollEffect = null) {
            item { Breadcrumb(path, onOpenDirectory) }
            when (val current = state) {
                RimeFilesViewModel.State.Loading -> item { ProgressRow(stringResource(R.string.rime_loading)) }
                is RimeFilesViewModel.State.Failed -> item {
                    NoteText(stringResource(R.string.rime_files_failed, current.message))
                }
                is RimeFilesViewModel.State.Ready -> if (current.entries.isEmpty()) {
                    item { NoteText(stringResource(R.string.rime_files_empty)) }
                } else {
                    items(current.entries, key = { it.info.relativePath }) { entry ->
                        FuyaoCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)) {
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
            FuyaoIcon(
                ImageVector.vectorResource(R.drawable.ic_ms_chevron_right), null,
                modifier = Modifier.padding(vertical = 8.dp).size(20.dp),
                tint = AppUiTheme.palette.muted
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
    NavigationTitleSource({ onOpenDirectory(path) }) { open ->
        FuyaoText(
            text = label,
            modifier = Modifier.linkTitle()
                .clip(ing.fuyaoskyrocket.keyboard.ui.compose.ContinuousCornerShape(10.dp))
                .then(
                    if (current) Modifier
                    else Modifier.clickable(onClickLabel = stringResource(R.string.rime_open_folder, label), onClick = open)
                )
                .padding(horizontal = 8.dp, vertical = 8.dp),
            style = AppUiTheme.textStyles.body,
            color = if (current) AppUiTheme.palette.foreground else AppUiTheme.palette.accent
        )
    }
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
    val details = if (info.isDirectory) null else {
        val time = dateTimeText(info.lastModified)
        remember(context, info.size, time) { Formatter.formatShortFileSize(context, info.size) + "\n" + time }
    }
    NavigationTitleSource({
        if (info.isDirectory) onOpenDirectory(info.relativePath) else onOpenFile(info.relativePath)
    }) { open ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    enabled = openable,
                    onClickLabel = stringResource(
                        if (info.isDirectory) R.string.rime_open_folder else R.string.rime_open_file, info.name
                    ),
                    onClick = open,
                )
                .padding(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val kind = when {
                info.isDirectory -> R.string.rime_directory_label
                entry.isText -> R.string.rime_text_label
                else -> R.string.rime_readonly_label
            }
            val icon = when {
                info.isDirectory -> R.drawable.ic_ms_folder
                entry.isText -> R.drawable.ic_ms_description
                else -> R.drawable.ic_ms_edit_off
            }
            FuyaoIcon(ImageVector.vectorResource(icon), null, Modifier.size(24.dp), tint = AppUiTheme.palette.foreground)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                FuyaoText(text = info.name, modifier = Modifier.linkTitle(), style = AppUiTheme.textStyles.body)
                FuyaoText(
                    text = listOfNotNull(stringResource(kind), details).joinToString("\n"),
                    style = AppUiTheme.textStyles.body,
                    color = AppUiTheme.palette.muted
                )
            }
            if (info.isDirectory) {
                FuyaoIcon(
                    imageVector = ImageVector.vectorResource(R.drawable.ic_ms_chevron_right),
                    contentDescription = null,
                    tint = AppUiTheme.palette.muted
                )
            }
        }
    }
}
