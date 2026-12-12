// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedSettings
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScaffold
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.BackgroundOptions
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.KeyboardPreview
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.RichSymbolsOptions
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.ThemeOptions
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim
import top.yukonga.miuix.kmp.glass.GlassScrollableTabRow

private enum class KeyboardTab(val label: Int) {
    Style(R.string.theme), Background(R.string.tab_background), Layout(R.string.layout_group),
    Symbols(R.string.swipe_fuyao_key), Candidates(R.string.tab_candidates), Feedback(R.string.tab_feedback)
}

class KeyboardSettingsFragment : ComposeFragment(R.string.keyboard_settings) {
    @Composable
    override fun Content() {
        var tab by rememberSaveable { mutableStateOf(KeyboardTab.Style) }
        val scrollStates = rememberSaveableStateHolder()
        val app = AppPrefs.getInstance()
        SettingsScaffold(fixedTitle = true) { insets ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)) {
                val wide = maxWidth >= 640.dp && (maxWidth > maxHeight || maxWidth >= 900.dp)
                val previewHeight = (maxHeight * 0.36f).coerceAtMost(284.dp)
                @Composable
                fun Controls(modifier: Modifier) {
                    Column(modifier) {
                        GlassScrollableTabRow(
                            tabs = KeyboardTab.entries.map { stringResource(it.label) },
                            selectedIndex = tab.ordinal,
                            onSelect = { tab = KeyboardTab.entries[it] },
                            backdrop = null,
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 12.dp)
                        )
                        scrollStates.SaveableStateProvider(tab.name) {
                            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                                .padding(top = 6.dp, bottom = 12.dp)) {
                                when (tab) {
                                    KeyboardTab.Style -> ThemeOptions { navigateWithAnim(SettingsRoute.ClassicThemes) }
                                    KeyboardTab.Background -> BackgroundOptions { navigateWithAnim(SettingsRoute.HyperOsDiagnostics) }
                                    KeyboardTab.Layout -> with(app.keyboard) {
                                        Group(R.string.layout_group, useSystemFont, keyLabelPercent, keyboardHeightPercent,
                                            keyboardSidePadding, keyboardBottomPadding, expandKeypressArea)
                                        Group(R.string.keys_group, keepLettersUppercase, popupOnKeyPress, showLangSwitchKey,
                                            langSwitchKeyBehavior, expandToolbarByDefault, toolbarNumRowOnPassword,
                                            showVoiceInputButton, preferredVoiceInput, focusChangeResetKeyboard)
                                    }
                                    KeyboardTab.Symbols -> {
                                        RichSymbolsOptions()
                                        with(app.keyboard) {
                                            Group(R.string.shortcuts_group, spaceSwipeMoveCursor, spaceKeyLongPressBehavior,
                                                longPressDelay)
                                        }
                                    }
                                    KeyboardTab.Candidates -> {
                                        with(app.keyboard) {
                                            Group(R.string.tab_candidates, inlineSuggestions, horizontalCandidateStyle,
                                                expandedCandidateStyle, expandedCandidateGridSpanCount)
                                        }
                                        SectionHeader(stringResource(R.string.candidates_window))
                                        ManagedSettings(app.candidates)
                                    }
                                    KeyboardTab.Feedback -> FeedbackOptions(app.keyboard)
                                }
                            }
                        }
                    }
                }

                if (wide) {
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        KeyboardPreview(Modifier.weight(1f).fillMaxHeight().padding(12.dp), tab == KeyboardTab.Candidates)
                        Controls(Modifier.weight(1.1f).fillMaxHeight())
                    }
                } else {
                    Column(Modifier.fillMaxSize().widthIn(max = 720.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        KeyboardPreview(
                            Modifier.fillMaxWidth().height(previewHeight).padding(horizontal = 12.dp, vertical = 6.dp),
                            tab == KeyboardTab.Candidates
                        )
                        Controls(Modifier.fillMaxWidth().weight(1f))
                    }
                }
            }
        }
    }

    override fun onStop() {
        ThemeManager.syncToDeviceEncryptedStorage()
        AppPrefs.getInstance().syncToDeviceEncryptedStorage()
        super.onStop()
    }
}

@Composable
internal fun AppPrefs.Keyboard.Group(title: Int?, vararg fields: ManagedPreference<*>) {
    if (title != null) SectionHeader(stringResource(title))
    val rows = managedPreferencesUi.associateBy { it.key }
    ManagedSettings(this, fields.mapNotNull { rows[it.key] })
}
