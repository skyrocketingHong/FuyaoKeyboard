// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.clipboard.SavedPhrases
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScreen
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.lazyRoute
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

class PhrasesFragment : ComposeFragment(R.string.phrases) {
    private val route by lazyRoute<SettingsRoute.Phrases>()
    @Composable override fun Content() {
        val items by SavedPhrases.items.collectAsStateWithLifecycle()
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
            scope.launch {
                val result = SavedPhrases.update(old, value)
                busy = false
                if (result == R.string.done) close() else error = result
            }
        }
        LaunchedEffect(Unit) { if (SavedPhrases.load() != R.string.done) error = R.string.phrase_problem }
        BackHandler(enabled = editing || deleting) { close() }
        if (editing) {
            val focus = remember { FocusRequester() }
            val window = LocalWindowInfo.current
            SettingsScreen(Modifier.imePadding()) {
                SettingsGroup {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        TextField(state = draft, modifier = Modifier.fillMaxWidth().focusRequester(focus),
                            label = stringResource(if (old == null) R.string.phrase_add else R.string.edit),
                            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 2, maxHeightInLines = 5),
                            readOnly = busy)
                        if (error != 0) Text(stringResource(error), color = MiuixTheme.colorScheme.error)
                        Spacer(Modifier.height(16.dp))
                        DialogButtons(stringResource(R.string.save), !busy && draft.text.isNotBlank(), ::close) {
                            save(draft.text.toString())
                        }
                    }
                }
            }
            LaunchedEffect(window) {
                withFrameNanos { }
                snapshotFlow { window.isWindowFocused }.first { it }
                if (focus.requestFocus()) controller?.show()
            }
            return
        }
        SettingsScreen {
            SettingsGroup {
                TextButton(stringResource(R.string.phrase_add), onClick = { open(null) },
                    modifier = Modifier.fillMaxWidth())
                if (items == null && error != 0) Text(stringResource(error), Modifier.padding(16.dp))
                items.orEmpty().forEach { phrase ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(phrase, Modifier.weight(1f).clickable(onClickLabel = stringResource(R.string.edit)) {
                            open(phrase)
                        }.padding(vertical = 14.dp), maxLines = 3, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = { open(phrase) }) {
                            Icon(painterResource(R.drawable.gb_key_edit), stringResource(R.string.edit))
                        }
                        IconButton(onClick = { open(phrase, true) }) {
                            Icon(painterResource(R.drawable.gb_key_delete), stringResource(R.string.delete),
                                tint = MiuixTheme.colorScheme.error)
                        }
                    }
                }
            }
            OverlayDialog(show = deleting, onDismissRequest = ::close, title = stringResource(R.string.phrase_delete)) {
                Column {
                    Text(old.orEmpty(), maxLines = 4, overflow = TextOverflow.Ellipsis)
                    if (error != 0) Text(stringResource(error), color = MiuixTheme.colorScheme.error)
                    Spacer(Modifier.height(16.dp))
                    DialogButtons(stringResource(R.string.delete), !busy, ::close, destructive = true) { save(null) }
                }
            }
        }
    }
}
