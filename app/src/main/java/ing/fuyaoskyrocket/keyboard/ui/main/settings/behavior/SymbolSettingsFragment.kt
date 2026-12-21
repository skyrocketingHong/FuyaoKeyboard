/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.emoji.EmojiLibrary
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceFragment
import ing.fuyaoskyrocket.keyboard.data.prefs.PreferenceGroup
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SymbolSettingsFragment : ManagedPreferenceFragment(AppPrefs.getInstance().symbols) {
    @Composable override fun Preferences() = with(AppPrefs.getInstance().symbols) {
        PreferenceGroup(R.string.settings_emoji_display, hideUnsupportedEmojis, defaultEmojiSkinTone)
    }

    @Composable
    override fun ExtraSettings() {
        val state by EmojiLibrary.state.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { EmojiLibrary.load() }
        EmojiFontOptions(state)
        SettingsGroup {
            License()
        }
    }

    @Composable
    private fun License() {
        var show by rememberSaveable { mutableStateOf(false) }
        FuyaoPreference(stringResource(R.string.emoji_license),
            leading = { AppSymbolIcon(AppSymbol.Info, null) }, onClick = { show = true })
        FuyaoDialog(show = show, title = stringResource(R.string.emoji_license), onDismissRequest = { show = false }) {
            val resources = LocalContext.current.resources
            val license by produceState("", resources) {
                value = withContext(Dispatchers.IO) {
                    listOf(R.raw.emoji_font_sources, R.raw.emoji_licenses, R.raw.cjk_notices, R.raw.clipboard_nouns_license).joinToString("\n\n") { id ->
                        resources.openRawResource(id).bufferedReader().use { it.readText() }
                    }
                }
            }
            FuyaoText(
                text = license,
                style = AppUiTheme.textStyles.body,
                modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())
            )
            FuyaoTextButton(
                text = stringResource(android.R.string.ok), onClick = { show = false },
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
            )
        }
    }
}
