// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.text.format.Formatter
import android.view.Gravity
import android.widget.TextView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiFont
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiFonts
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun EmojiFontOptions() {
    val state by EmojiFonts.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { EmojiFonts.load() }
    val enabled = state.ready && !state.busy
    val choices = state.choices
    val ink = MiuixTheme.colorScheme.onSurfaceContainer.toArgb()
    var deleting by rememberSaveable { mutableStateOf<EmojiFont?>(null) }

    SectionHeader(stringResource(R.string.emoji_style))
    SettingsGroup {
        AndroidView(
            factory = { context ->
                TextView(context).apply {
                    gravity = Gravity.CENTER
                    textSize = 28f
                    text = "😀  🥳  🐼  🍏  🚀"
                }
            },
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            update = { preview ->
                preview.setTextColor(ink)
                preview.typeface = state.typeface
                if (state.typeface == null) preview.applyKeyboardFont()
            }
        )
        OverlayDropdownPreference(
            title = stringResource(R.string.emoji_font),
            summary = stringResource(R.string.emoji_local_only),
            items = choices.map { stringResource(it.label) },
            selectedIndex = choices.indexOf(state.selected),
            enabled = enabled,
            onSelectedIndexChange = { EmojiFonts.select(choices[it]) }
        )
        state.error?.let { NoteText(stringResource(it)) }
    }

    SectionHeader(stringResource(R.string.emoji_online_fonts))
    SettingsGroup {
        for (font in EmojiFont.online) {
            val downloading = state.downloading == font
            val installed = font in state.installed
            val size = Formatter.formatShortFileSize(LocalContext.current, checkNotNull(font.asset).bytes)
            val status = when {
                downloading -> "${state.percent}%"
                installed -> stringResource(R.string.emoji_font_ready)
                else -> null
            }
            BasicComponent(
                title = stringResource(font.label),
                summary = listOfNotNull(size, status).joinToString("  "),
                endActions = {
                    if (installed) {
                        DeleteButton(R.string.delete, enabled) { deleting = font }
                    } else {
                        TextButton(
                            text = stringResource(if (downloading) android.R.string.cancel else R.string.emoji_font_download),
                            enabled = enabled || downloading && state.percent < 100,
                            onClick = { if (downloading) EmojiFonts.cancel() else EmojiFonts.download(font) }
                        )
                    }
                }
            )
        }
    }

    deleting?.let { font ->
        OverlayDialog(show = true, title = stringResource(R.string.emoji_font_delete, stringResource(font.label)),
            onDismissRequest = { deleting = null }) {
            Column {
                Text(stringResource(if (font == state.selected) R.string.emoji_font_delete_active
                    else R.string.emoji_font_delete_detail))
                Spacer(Modifier.height(16.dp))
                DialogButtons(stringResource(R.string.delete), enabled, { deleting = null }, destructive = true) {
                    deleting = null
                    EmojiFonts.delete(font)
                }
            }
        }
    }
}
