/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.view.Gravity
import android.widget.TextView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiCatalog
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiLibrary
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceFragment
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.input.picker.PickerData
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

class SymbolSettingsFragment : ManagedPreferenceFragment(AppPrefs.getInstance().symbols) {
    @Composable
    override fun ExtraSettings() {
        val state by EmojiLibrary.state.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { EmojiLibrary.load() }
        val enabled = state.ready && !state.busy
        val catalog = state.catalog
        val ink = MiuixTheme.colorScheme.onSurfaceContainer.toArgb()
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
                update = { it.typeface = state.typeface; it.setTextColor(ink) }
            )
            OverlayDropdownPreference(
                title = stringResource(R.string.emoji_font),
                summary = stringResource(R.string.emoji_local_only),
                items = listOf(stringResource(R.string.system_default), stringResource(R.string.emoji_mono)),
                selectedIndex = if (state.typeface == null) 0 else 1,
                enabled = enabled,
                onSelectedIndexChange = { EmojiLibrary.selectMonochrome(it == 1) }
            )
        }
        SectionHeader(stringResource(R.string.emoji_catalog))
        SettingsGroup {
            val version = catalog?.version ?: EmojiCatalog.BUILTIN_VERSION
            val count = catalog?.size ?: PickerData.Emoji.sumOf { it.second.size }
            val title = if (catalog == null) R.string.emoji_builtin else R.string.emoji_downloaded
            val summary = stringResource(title, version, count)
            SettingsAction(
                if (state.busy) R.string.emoji_working else R.string.emoji_check,
                state.result?.let { "$summary\n${stringResource(it)}" } ?: summary,
                enabled = enabled, onClick = EmojiLibrary::update
            )
            if (catalog != null) {
                SettingsAction(R.string.emoji_restore, enabled = enabled, onClick = EmojiLibrary::restore)
            }
            License()
        }
    }

    @Composable
    private fun License() {
        var show by rememberSaveable { mutableStateOf(false) }
        SettingsAction(R.string.emoji_license) { show = true }
        WindowDialog(show = show, title = stringResource(R.string.emoji_license), onDismissRequest = { show = false }) {
            val resources = LocalContext.current.resources
            val license by produceState("", resources) {
                value = withContext(Dispatchers.IO) {
                    listOf(R.raw.emoji_licenses, R.raw.cjk_notices).joinToString("\n\n") { id ->
                        resources.openRawResource(id).bufferedReader().use { it.readText() }
                    }
                }
            }
            Text(
                text = license,
                style = MiuixTheme.textStyles.body2,
                modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())
            )
            TextButton(
                text = stringResource(android.R.string.ok), onClick = { show = false },
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
            )
        }
    }
}
