/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main

import android.content.ClipData
import android.content.ClipDescription
import android.content.Intent
import android.os.Bundle
import android.os.PersistableBundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.clipboard.ClipboardManager
import ing.fuyaoskyrocket.keyboard.data.clipboard.db.ClipboardEntry
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoKeyboardTheme
import ing.fuyaoskyrocket.keyboard.utils.clipboardManager
import ing.fuyaoskyrocket.keyboard.utils.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme

class ClipboardEditActivity : ComponentActivity() {
    // Keep drafts in memory across rotation without saving clipboard text into a Bundle.
    class Draft : ViewModel() {
        var entry by mutableStateOf<ClipboardEntry?>(null)
        var text = TextFieldState()
    }

    private val draft by viewModels<Draft>()
    private var loadJob: Job? = null
    private var saving by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setRecentsScreenshotEnabled(false)
        if (draft.entry == null) loadEntry(intent)
        setContent {
            FuyaoKeyboardTheme {
                draft.entry?.let { entry -> key(entry.id) { Editor(entry) } }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        loadEntry(intent)
    }

    private fun loadEntry(intent: Intent) {
        loadJob?.cancel()
        draft.entry = null
        loadJob = lifecycleScope.launch {
            val id = intent.getIntExtra(ENTRY_ID, -1)
            val latest = if (intent.getBooleanExtra(LAST_ENTRY, false)) ClipboardManager.lastEntry else null
            val entry = latest?.takeIf { it.id == id } ?: ClipboardManager.get(id)
            if (entry == null) {
                finish()
                return@launch
            }
            draft.text = TextFieldState(entry.text)
            draft.entry = entry
        }
    }

    @Composable
    private fun Editor(entry: ClipboardEntry) {
        val focus = remember { FocusRequester() }
        Card {
            Column(
                Modifier.widthIn(max = 520.dp).fillMaxWidth().imePadding()
                    .verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(R.string.edit_clipboard), style = MiuixTheme.textStyles.title2)
                TextField(
                    state = draft.text,
                    label = stringResource(R.string.clipboard_edit_text_hint), useLabelAsPlaceholder = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 8),
                    readOnly = saving,
                    keyboardOptions = if (entry.sensitive) KeyboardOptions(keyboardType = KeyboardType.Password)
                        else KeyboardOptions.Default
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(stringResource(android.R.string.copy), onClick = { save(entry, copy = true) },
                        enabled = !saving, modifier = Modifier.weight(1f))
                    TextButton(stringResource(android.R.string.cancel), onClick = ::finish,
                        enabled = !saving, modifier = Modifier.weight(1f))
                    TextButton(stringResource(R.string.save), onClick = { save(entry, copy = false) },
                        enabled = !saving, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
        LaunchedEffect(focus) { focus.requestFocus() }
    }

    private fun save(entry: ClipboardEntry, copy: Boolean) {
        if (saving) return
        val text = draft.text.text.toString()
        saving = true
        lifecycleScope.launch {
            try {
                ClipboardManager.updateText(entry.id, text)
                if (copy) {
                    val clip = ClipData.newPlainText("", text)
                    if (entry.sensitive) {
                        clip.description.extras = PersistableBundle().apply {
                            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                        }
                    }
                    clipboardManager.setPrimaryClip(clip)
                }
                if (draft.entry === entry) finish()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                toast(error)
            } finally {
                saving = false
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !saving) finish()
    }

    companion object {
        const val ENTRY_ID = "id"
        const val LAST_ENTRY = "last_entry"
    }
}
