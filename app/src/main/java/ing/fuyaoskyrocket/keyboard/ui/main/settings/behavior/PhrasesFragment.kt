// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.foundation.clickable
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
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

class PhrasesFragment : ComposeFragment(R.string.phrases) {
    @Composable override fun Content() {
        val items by SavedPhrases.items.collectAsStateWithLifecycle()
        val scope = rememberCoroutineScope()
        var old by rememberSaveable { mutableStateOf<String?>(null) }
        var editing by rememberSaveable { mutableStateOf(false) }
        var deleting by rememberSaveable { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableIntStateOf(0) }
        val draft = rememberTextFieldState()
        fun open(text: String?, delete: Boolean = false) {
            old = text
            draft.setTextAndPlaceCursorAtEnd(text.orEmpty())
            error = 0
            deleting = delete
            editing = !delete
        }
        fun close() {
            if (!busy) { editing = false; deleting = false }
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
        SettingsScreen {
            SettingsGroup {
                TextButton(stringResource(R.string.phrase_add), onClick = { open(null) },
                    enabled = items != null, modifier = Modifier.fillMaxWidth())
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
        }
        OverlayDialog(show = editing || deleting, onDismissRequest = ::close,
            title = stringResource(if (deleting) R.string.phrase_delete else if (old == null) R.string.phrase_add else R.string.edit)) {
            Column {
                if (deleting) Text(old.orEmpty(), maxLines = 4, overflow = TextOverflow.Ellipsis)
                else TextField(state = draft, modifier = Modifier.fillMaxWidth(), label = stringResource(R.string.phrases))
                if (error != 0) Text(stringResource(error), color = MiuixTheme.colorScheme.error)
                Spacer(Modifier.height(16.dp))
                DialogButtons(stringResource(if (deleting) R.string.delete else R.string.save),
                    !busy && (deleting || draft.text.isNotBlank()), ::close, destructive = deleting) {
                    save(if (deleting) null else draft.text.toString())
                }
            }
        }
    }
}
