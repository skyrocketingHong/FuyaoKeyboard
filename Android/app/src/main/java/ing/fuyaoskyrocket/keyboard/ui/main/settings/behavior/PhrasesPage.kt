// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import ing.fuyaoskyrocket.keyboard.ui.main.settings.KeyboardPage
import ing.fuyaoskyrocket.ui.component.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import ing.fuyaoskyrocket.keyboard.ui.compose.ClipboardEditor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.clipboard.SavedPhrases
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScreen
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import kotlinx.coroutines.launch

internal const val PhraseShortcut = "phrase_shortcut"

@Composable
internal fun KeyboardPage.PhrasesPage() {
    val route = route<SettingsRoute.Phrases>()
    WithHeader(R.string.phrases) {
        val items by SavedPhrases.items.collectAsStateWithLifecycle()
        val exits = rememberDeleteEffects(items.orEmpty())
        val scope = rememberCoroutineScope()
        var old by rememberSaveable { mutableStateOf<String?>(null) }
        var editing by rememberSaveable { mutableStateOf(route.add) }
        var deleting by rememberSaveable { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableIntStateOf(0) }
        val draft = rememberTextFieldState()
        val controller = LocalSoftwareKeyboardController.current
        fun open(text: String?, delete: Boolean = false) {
            old = text
            draft.setTextAndPlaceCursorAtEnd(text.orEmpty())
            error = 0
            deleting = delete
            editing = !delete
        }
        fun close() {
            if (busy) return
            if (editing) controller?.hide()
            editing = false
            deleting = false
        }
        fun save(value: String?) {
            if (busy) return
            busy = true
            val original = old
            if (value == null && original != null) exits.capture(original)
            scope.launch {
                val result = SavedPhrases.update(original, value)
                if (result != R.string.done && original != null) exits.cancel(original)
                busy = false
                if (result == R.string.done) close() else error = result
            }
        }
        var pendingEdit by rememberSaveable { mutableStateOf(route.editKey) }
        val requests = remember(entry) { entry.savedStateHandle.getStateFlow(PhraseShortcut, false) }
        LaunchedEffect(entry) {
            if (SavedPhrases.load() != R.string.done) error = R.string.phrase_problem
            fun edit(key: String) {
                val phrase = SavedPhrases.items.value?.firstOrNull { SavedPhrases.editKey(it) == key }
                if (phrase != null) open(phrase) else error = R.string.phrase_problem
            }
            pendingEdit?.let { edit(it) }
            pendingEdit = null
            entry.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                requests.collect { requested ->
                    if (requested) {
                        if (!editing && !deleting && !busy) {
                            if (route.add) open(null) else route.editKey?.let { edit(it) }
                        }
                        entry.savedStateHandle[PhraseShortcut] = false
                    }
                }
            }
        }
        FuyaoBackHandler(enabled = editing || deleting) { close() }
        if (editing) {
            val focus = remember { FocusRequester() }
            val window = LocalWindowInfo.current
            SettingsScreen(privateContent = true) {
                SettingsGroup {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        ClipboardEditor(
                            draft, stringResource(if (old == null) R.string.phrase_add else R.string.edit), focus, busy,
                            cancel = ::close, save = { save(draft.text.toString()) }, error = error
                        )
                    }
                }
            }
            LaunchedEffect(entry, window) {
                entry.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    withFrameNanos { }
                    snapshotFlow { window.isWindowFocused }.first { it }
                    if (focus.requestFocus()) controller?.show()
                }
            }
            return@WithHeader
        }
        SettingsScreen(privateContent = true, viewPort = Modifier.deleteViewport(exits)) {
            SettingsGroup {
                SettingsAction(R.string.phrase_add) { open(null) }
                if (!deleting && error != 0) FuyaoText(stringResource(error), Modifier.padding(16.dp))
                items.orEmpty().forEach { phrase ->
                    Row(Modifier.fillMaxWidth().deleteRow(exits, phrase, privateContent = true).FuyaoSettingsSurface().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        FuyaoText(phrase, Modifier.weight(1f).clickable(onClickLabel = stringResource(R.string.edit)) {
                            open(phrase)
                        }.padding(vertical = 14.dp), maxLines = 3, overflow = TextOverflow.Ellipsis)
                        FuyaoIconButton(onClick = { open(phrase) }) {
                            FuyaoIcon(ImageVector.vectorResource(R.drawable.ic_ms_edit), stringResource(R.string.edit))
                        }
                        FuyaoIconButton(onClick = { open(phrase, true) }) {
                            FuyaoIcon(ImageVector.vectorResource(R.drawable.ic_ms_delete), stringResource(R.string.delete),
                                tint = ing.fuyaoskyrocket.ui.AppUiTheme.errorText)
                        }
                    }
                }
            }
            FuyaoDialog(show = deleting, onDismissRequest = ::close, title = stringResource(R.string.phrase_delete)) {
                Column {
                    FuyaoText(old.orEmpty(), maxLines = 4, overflow = TextOverflow.Ellipsis)
                    if (error != 0) FuyaoText(stringResource(error), color = ing.fuyaoskyrocket.ui.AppUiTheme.errorText)
                    Spacer(Modifier.height(16.dp))
                    DialogButtons(stringResource(R.string.delete), !busy, ::close, destructive = true) { save(null) }
                }
            }
        }
    }
}
