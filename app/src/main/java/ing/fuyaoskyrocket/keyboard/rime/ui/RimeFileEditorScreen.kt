/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.rime.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.ShowMessages
import ing.fuyaoskyrocket.keyboard.ui.compose.UiMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/** Edits one text file of the Rime user directory. */
class RimeFileEditorViewModel(val path: String) : ViewModel() {

    data class EditorState(
        /** Whether the file has been read; until then there is nothing to show. */
        val loaded: Boolean = false,
        val text: TextFieldState = TextFieldState(),
        val savedText: String = "",
        /** The file does not exist yet; the first save creates it. */
        val isNew: Boolean = false,
        /** Set when the file cannot be edited as text; its message replaces the field. */
        val readOnly: UiMessage? = null,
        val saving: Boolean = false,
    ) {
        val modified: Boolean
            get() = loaded && readOnly == null && !text.text.contentEquals(savedText)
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
                                loaded = true, text = TextFieldState(content, androidx.compose.ui.text.TextRange.Zero), savedText = content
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

    /** Writes the text and reloads the engine. */
    fun save() {
        val current = _state.value
        if (!current.modified || current.saving) return
        val content = current.text.text.toString()
        _state.value = current.copy(saving = true)
        viewModelScope.launch {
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
        _state.value = _state.value.copy(text = TextFieldState(_state.value.savedText))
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
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onKeepEditing: () -> Unit,
    messages: Flow<UiMessage>,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    snackbarHostState.ShowMessages(messages)

    FuyaoScreen(
        modifier = Modifier.imePadding(),
        snackbarHostState = snackbarHostState,
        bottomBar = {
            if (state.loaded && state.readOnly == null) SaveBar(state, onSave)
        }
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets)) {
            when {
                !state.loaded -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }

                // a file that cannot be read as text is only reported, not shown
                state.readOnly != null -> NoteText(stringResource(state.readOnly.resId, *state.readOnly.args))
                else -> TextField(
                    state = state.text,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    textStyle = MiuixTheme.textStyles.body2.copy(fontFamily = FontFamily.Monospace),
                    label = if (state.isNew) stringResource(R.string.rime_new_file) else "",
                    useLabelAsPlaceholder = true,
                    lineLimits = TextFieldLineLimits.MultiLine()
                )
            }
        }
    }
    WindowDialog(
        show = discardRequested && state.modified, onDismissRequest = onKeepEditing,
        title = stringResource(R.string.rime_discard_changes_title),
        summary = stringResource(R.string.rime_discard_changes_message)
    ) {
        DialogButtons(stringResource(R.string.rime_discard), !state.saving, onKeepEditing,
            destructive = true, cancel = stringResource(R.string.rime_keep_editing), accept = onDiscard)
    }
}

/** Save is the only action of the editor; it is enabled while the text differs from the file. */
@Composable
private fun SaveBar(state: RimeFileEditorViewModel.EditorState, onSave: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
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
                    style = MiuixTheme.textStyles.body2
                )
            }
            if (state.modified && !state.saving) Text(stringResource(R.string.rime_pending_save),
                style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Spacer(modifier = Modifier.weight(1f))
            TextButton(stringResource(R.string.rime_save), onClick = onSave, enabled = state.modified && !state.saving,
                colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
}
