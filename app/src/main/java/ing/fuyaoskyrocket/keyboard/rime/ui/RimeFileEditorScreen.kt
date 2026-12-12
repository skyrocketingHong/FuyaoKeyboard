/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.ShowMessages
import ing.fuyaoskyrocket.keyboard.ui.compose.UiMessage

/** Edits one text file of the Rime user directory. */
class RimeFileEditorViewModel(val path: String) : ViewModel() {

    data class EditorState(
        /** Whether the file has been read; until then there is nothing to show. */
        val loaded: Boolean = false,
        val text: TextFieldValue = TextFieldValue(),
        val savedText: String = "",
        /** The file does not exist yet; the first save creates it. */
        val isNew: Boolean = false,
        /** Set when the file cannot be edited as text; its message replaces the field. */
        val readOnly: UiMessage? = null,
        val saving: Boolean = false,
    ) {
        val modified: Boolean
            get() = loaded && readOnly == null && text.text != savedText
    }

    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state.asStateFlow()

    private val messageChannel = Channel<UiMessage>(Channel.BUFFERED)

    /** The outcome of a save. */
    val messages: Flow<UiMessage> = messageChannel.receiveAsFlow()

    init {
        viewModelScope.launch {
            runSafely {
                withContext(Dispatchers.IO) {
                    val files = RimeRepository.files
                    when {
                        !files.canEdit(path) ->
                            EditorState(loaded = true, readOnly = UiMessage(R.string.rime_file_read_only))

                        !files.exists(path) -> EditorState(loaded = true, isNew = true)
                        !files.isTextFile(path) ->
                            EditorState(loaded = true, readOnly = UiMessage(R.string.rime_file_read_only))

                        else -> {
                            val content = files.read(path)
                            EditorState(
                                loaded = true, text = TextFieldValue(content), savedText = content
                            )
                        }
                    }
                }
            }.onSuccess { _state.value = it }
                .onFailure {
                    _state.value = EditorState(
                        loaded = true,
                        readOnly = UiMessage(R.string.rime_file_read_failed, failureReason(it))
                    )
                }
        }
    }

    fun onTextChange(value: TextFieldValue) {
        _state.value = _state.value.copy(text = value)
    }

    /** Writes the text and reloads the engine. */
    fun save() {
        val current = _state.value
        if (!current.modified || current.saving) return
        _state.value = current.copy(saving = true)
        viewModelScope.launch {
            val content = current.text.text
            runSafely { RimeRepository.saveFile(path, content) }
                .onSuccess { result ->
                    // text typed while saving stays unsaved
                    _state.value = _state.value.copy(savedText = content, isNew = false, saving = false)
                    val message = if (result.success) {
                        UiMessage(R.string.rime_file_saved)
                    } else {
                        UiMessage(R.string.rime_file_saved_reload_failed)
                    }
                    messageChannel.send(message)
                }
                .onFailure {
                    _state.value = _state.value.copy(saving = false)
                    messageChannel.send(UiMessage(R.string.rime_file_save_failed, failureReason(it)))
                }
        }
    }

    /** Goes back to the content that is stored on disk. */
    fun discardChanges() {
        _state.value = _state.value.copy(text = TextFieldValue(_state.value.savedText))
    }
}

/**
 * The editor for one file. [discardRequested] opens the confirmation for leaving with unsaved
 * changes, which the host fragment asks for when the user navigates back.
 */
@Composable
fun RimeFileEditorScreen(
    state: RimeFileEditorViewModel.EditorState,
    discardRequested: Boolean,
    onTextChange: (TextFieldValue) -> Unit,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onKeepEditing: () -> Unit,
    messages: Flow<UiMessage>,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    snackbarHostState.ShowMessages(messages)

    FuyaoScreen(
        snackbarHostState = snackbarHostState,
        bottomBar = {
            if (state.loaded && state.readOnly == null) SaveBar(state, onSave)
        }
    ) {
        when {
            !state.loaded -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }

            // a file that cannot be read as text is only reported, not shown
            state.readOnly != null -> NoteText(stringResource(state.readOnly.resId, *state.readOnly.args))
            else -> TextField(
                value = state.text,
                onValueChange = onTextChange,
                modifier = Modifier.fillMaxSize(),
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                placeholder = if (state.isNew) {
                    { Text(stringResource(R.string.rime_new_file)) }
                } else {
                    null
                }
            )
        }
    }

    if (discardRequested && state.modified) {
        AlertDialog(
            onDismissRequest = onKeepEditing,
            confirmButton = {
                TextButton(onClick = onKeepEditing) {
                    Text(stringResource(R.string.rime_keep_editing))
                }
            },
            dismissButton = {
                TextButton(onClick = onDiscard) {
                    Text(stringResource(R.string.rime_discard))
                }
            },
            title = { Text(stringResource(R.string.rime_discard_changes_title)) },
            text = { Text(stringResource(R.string.rime_discard_changes_message)) }
        )
    }
}

/** Save is the only action of the editor; it is enabled while the text differs from the file. */
@Composable
private fun SaveBar(state: RimeFileEditorViewModel.EditorState, onSave: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (state.saving) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.rime_saving),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            Button(onClick = onSave, enabled = state.modified && !state.saving) {
                Text(stringResource(R.string.rime_save))
            }
        }
    }
}
