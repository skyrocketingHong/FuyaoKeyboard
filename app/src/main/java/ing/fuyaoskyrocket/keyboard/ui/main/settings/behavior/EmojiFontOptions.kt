// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.text.format.Formatter
import android.view.Gravity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiCatalog
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiLibrary
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiResource
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision
import ing.fuyaoskyrocket.keyboard.input.AutoScaleTextView
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.popup.EmojiModifier
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun EmojiFontOptions(state: EmojiLibrary.State) {
    val enabled = state.ready && !state.busy
    val choices = state.choices
    val ink = MiuixTheme.colorScheme.onSurfaceContainer.toArgb()
    val symbols = AppPrefs.getInstance().symbols
    rememberPreferenceRevision(symbols)
    val tone = symbols.defaultEmojiSkinTone.getValue()
    val wave = remember(tone, state.catalog) { EmojiModifier.getPreferredTone("👋", tone) }
    var deleting by rememberSaveable { mutableStateOf<EmojiResource?>(null) }

    SectionHeader(stringResource(R.string.emoji_style))
    SettingsGroup {
        Box(Modifier.fillMaxWidth().padding(top = 10.dp), contentAlignment = Alignment.Center) {
            // Font-dependent space advances must not reflow the sample or resize the settings group.
            Row(Modifier.widthIn(max = 260.dp).fillMaxWidth()) {
                for (sample in listOf("😀", "🥳", "🐼", wave, "🚀")) {
                    val face = state.faceFor(sample)
                    AndroidView(
                        modifier = Modifier.weight(1f).height(48.dp),
                        factory = { context ->
                            AutoScaleTextView(context).apply {
                                gravity = Gravity.CENTER
                                isSingleLine = true
                                scaleMode = AutoScaleTextView.Mode.Proportional
                                textSize = 28f
                            }
                        },
                        update = { preview ->
                            preview.setTextColor(ink)
                            preview.typeface = face
                            if (face == null) preview.applyKeyboardFont()
                            preview.text = sample
                        }
                    )
                }
            }
        }
        OverlayDropdownPreference(
            title = stringResource(R.string.emoji_font),
            summary = stringResource(R.string.emoji_local_only),
            items = choices.map { stringResource(it?.label ?: R.string.system_default) },
            selectedIndex = choices.indexOf(state.selected),
            enabled = enabled,
            onSelectedIndexChange = { EmojiLibrary.select(choices[it]) }
        )
        if (state.statusFor == null) state.result?.let { NoteText(stringResource(it)) }
    }

    SectionHeader(stringResource(R.string.emoji_online_fonts))
    SettingsGroup {
        for (font in EmojiResource.fonts) {
            UpdateRow(font, state) { deleting = font }
        }
    }

    SectionHeader(stringResource(R.string.emoji_catalog))
    SettingsGroup {
        UpdateRow(EmojiResource.Unicode, state) { deleting = EmojiResource.Unicode }
    }

    state.pending?.let { update ->
        val size = Formatter.formatShortFileSize(LocalContext.current, update.revision.bytes)
        OverlayDialog(show = true, title = stringResource(R.string.rime_update_available),
            onDismissRequest = EmojiLibrary::dismissUpdate) {
            Column {
                Text(stringResource(update.source.label))
                Text("${update.revision.displayVersion}  $size")
                Spacer(Modifier.height(16.dp))
                DialogButtons(stringResource(R.string.rime_update), enabled, EmojiLibrary::dismissUpdate,
                    accept = EmojiLibrary::confirmUpdate)
            }
        }
    }

    deleting?.let { source ->
        val catalog = source == EmojiResource.Unicode
        val title = if (catalog) stringResource(R.string.emoji_restore)
            else stringResource(R.string.emoji_font_delete, stringResource(source.label))
        OverlayDialog(show = true, title = title, onDismissRequest = { deleting = null }) {
            Column {
                Text(stringResource(when {
                    catalog -> R.string.emoji_restore_detail
                    source == state.selected -> R.string.emoji_font_delete_active
                    else -> R.string.emoji_font_delete_detail
                }))
                Spacer(Modifier.height(16.dp))
                DialogButtons(stringResource(if (catalog) android.R.string.ok else R.string.delete),
                    enabled, { deleting = null }, destructive = true) {
                    deleting = null
                    EmojiLibrary.remove(source)
                }
            }
        }
    }
}

@Composable
private fun UpdateRow(source: EmojiResource, state: EmojiLibrary.State, remove: () -> Unit) {
    val active = source == state.working
    val enabled = state.ready && !state.busy
    val installed = state.installed[source]?.revision
    val catalog = source == EmojiResource.Unicode
    val local = when {
        catalog -> state.catalog?.let { stringResource(R.string.emoji_downloaded, it.version, it.size) }
            ?: stringResource(R.string.emoji_builtin, EmojiCatalog.BUILTIN_VERSION,
                ing.fuyaoskyrocket.keyboard.input.picker.PickerData.Emoji.sumOf { it.second.size })
        installed == null -> null
        else -> {
            val size = Formatter.formatShortFileSize(LocalContext.current, installed.bytes)
            val version = if (installed.version == "legacy") stringResource(R.string.emoji_font_ready)
                else installed.displayVersion
            "$version  $size"
        }
    }
    val status = when {
        active && state.percent < 0 -> stringResource(R.string.rime_checking)
        active -> "${state.percent}%"
        state.statusFor == source -> state.result?.let { stringResource(it) }
        else -> null
    }
    val action = when {
        active -> android.R.string.cancel
        installed != null -> R.string.rime_check
        catalog -> R.string.rime_update
        else -> R.string.emoji_font_download
    }
    BasicComponent(
        title = if (catalog) "Unicode Emoji" else stringResource(source.label),
        summary = listOfNotNull(local, status).joinToString("\n").ifEmpty { null },
        endActions = {
            TextButton(
                text = stringResource(action),
                enabled = enabled || active && state.percent < 100,
                onClick = { if (active) EmojiLibrary.cancel() else EmojiLibrary.checkLatest(source) }
            )
            if (installed != null) {
                DeleteButton(if (catalog) R.string.emoji_restore else R.string.delete, enabled, remove)
            }
        }
    )
}
