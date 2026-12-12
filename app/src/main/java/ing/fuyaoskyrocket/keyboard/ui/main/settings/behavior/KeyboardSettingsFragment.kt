// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedSettings
import ing.fuyaoskyrocket.keyboard.data.prefs.NumberSetting
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardSizeDraft
import ing.fuyaoskyrocket.keyboard.input.keyboard.bottomInsetOffsetRange
import ing.fuyaoskyrocket.keyboard.input.keyboard.bottomPaddingRange
import ing.fuyaoskyrocket.keyboard.input.keyboard.keyboardHeightRange
import ing.fuyaoskyrocket.keyboard.input.keyboard.maxKeyboardSidePaddingDp
import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditStyle
import ing.fuyaoskyrocket.keyboard.ui.compose.ComposeFragment
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScaffold
import ing.fuyaoskyrocket.keyboard.ui.compose.settingsScroll
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.BackgroundOptions
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.KeyboardPreview
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.PreviewBar
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.RichSymbolsOptions
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.ThemeOptions
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim
import top.yukonga.miuix.kmp.glass.GlassScrollableTabRow
import top.yukonga.miuix.kmp.preference.SwitchPreference

private enum class KeyboardTab(val label: Int) {
    Style(R.string.theme), Background(R.string.tab_background), Layout(R.string.layout_group),
    Toolbar(R.string.tab_toolbar), Symbols(R.string.swipe_fuyao_key), Candidates(R.string.tab_candidates),
    Feedback(R.string.tab_feedback)
}

class KeyboardSettingsFragment : ComposeFragment(R.string.keyboard_settings) {
    @Composable
    override fun Content() {
        var tab by rememberSaveable { mutableStateOf(KeyboardTab.Style) }
        var sizeDraft by remember(tab, LocalConfiguration.current.orientation) {
            mutableStateOf<KeyboardSizeDraft?>(null)
        }
        var preeditDraft by remember(tab, LocalConfiguration.current.orientation) {
            mutableStateOf<PreeditStyle?>(null)
        }
        val scrollStates = rememberSaveableStateHolder()
        val app = AppPrefs.getInstance()
        val previewBar = when (tab) {
            KeyboardTab.Toolbar -> PreviewBar.Toolbar
            KeyboardTab.Candidates -> PreviewBar.Candidates
            else -> PreviewBar.Default
        }
        SettingsScaffold(fixedTitle = true) { insets ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets),
                contentAlignment = Alignment.TopCenter) {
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
                        Crossfade(tab, Modifier.weight(1f), animationSpec = tween(140)) { page ->
                            scrollStates.SaveableStateProvider(page.name) {
                                Column(Modifier.fillMaxSize().settingsScroll()
                                    .verticalScroll(rememberScrollState(), overscrollEffect = null)
                                    .padding(top = 6.dp, bottom = 12.dp)) {
                                    when (page) {
                                        KeyboardTab.Style -> ThemeOptions { navigateWithAnim(SettingsRoute.ClassicThemes) }
                                        KeyboardTab.Background -> BackgroundOptions { navigateWithAnim(SettingsRoute.HyperOsDiagnostics) }
                                        KeyboardTab.Layout -> with(app.keyboard) {
                                            Group(R.string.layout_group, useSystemFont, keyLabelPercent, expandKeypressArea)
                                            LayoutSizeOptions(landscape = false) { sizeDraft = it }
                                            LayoutSizeOptions(landscape = true) { sizeDraft = it }
                                            Group(R.string.keys_group, keepLettersUppercase, showLangSwitchKey,
                                                langSwitchKeyBehavior, focusChangeResetKeyboard)
                                        }
                                        KeyboardTab.Toolbar -> {
                                            SettingsGroup {
                                                SettingsAction(R.string.voice_input_title) { navigateWithAnim(SettingsRoute.Voice) }
                                            }
                                            ToolbarOptions { sizeDraft = it }
                                        }
                                        KeyboardTab.Symbols -> {
                                            RichSymbolsOptions()
                                            with(app.keyboard) {
                                                Group(R.string.shortcuts_group, spaceSwipeMoveCursor, spaceKeyLongPressBehavior,
                                                    longPressDelay)
                                            }
                                        }
                                        KeyboardTab.Candidates -> {
                                            PreeditOptions { preeditDraft = it }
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
                }

                if (wide) {
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        KeyboardPreview(Modifier.weight(1f).fillMaxHeight().padding(12.dp),
                            previewBar, sizeDraft, preeditDraft)
                        Controls(Modifier.weight(1.1f).fillMaxHeight())
                    }
                } else {
                    Column(Modifier.widthIn(max = 720.dp).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        KeyboardPreview(
                            Modifier.fillMaxWidth().height(previewHeight).padding(horizontal = 12.dp, vertical = 6.dp),
                            previewBar, sizeDraft, preeditDraft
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
private fun AppPrefs.Keyboard.LayoutSizeOptions(landscape: Boolean, preview: (KeyboardSizeDraft?) -> Unit) {
    rememberPreferenceRevision(this)
    val config = LocalConfiguration.current
    val width = if (landscape) maxOf(config.screenWidthDp, config.screenHeightDp)
        else minOf(config.screenWidthDp, config.screenHeightDp)
    val ignore = if (landscape) ignoreSystemWindowInsetsLandscape else ignoreSystemWindowInsets
    val avoid = !ignore.getValue()
    @Composable
    fun slider(title: Int, field: ManagedPreference.PInt, range: IntRange, unit: String = "dp") {
        val value = field.getValue()
        NumberSetting(
            stringResource(title), value, field.defaultValue, range.first, range.last, unit,
            onReset = {
                field.sharedPreferences.edit { remove(field.key) }
                preview(null)
            },
            onPreview = { preview(if (it == value) null else KeyboardSizeDraft(field, it)) }
        ) {
            field.setValue(it)
            preview(null)
        }
    }
    SectionHeader(stringResource(if (landscape) R.string.landscape else R.string.portrait))
    SettingsGroup {
        slider(R.string.keyboard_height, if (landscape) keyboardHeightPercentLandscape else keyboardHeightPercent,
            keyboardHeightRange, "%")
        slider(R.string.keyboard_side_padding, if (landscape) keyboardSidePaddingLandscape else keyboardSidePadding,
            0..maxKeyboardSidePaddingDp(width).coerceAtLeast(1))
        SwitchPreference(
            title = stringResource(R.string.auto_avoid_bottom_bar),
            checked = avoid, onCheckedChange = { ignore.setValue(!it) }
        )
        if (avoid) {
            slider(R.string.bottom_inset_offset, if (landscape) bottomInsetOffsetLandscape else bottomInsetOffset,
                bottomInsetOffsetRange)
        }
        slider(R.string.keyboard_bottom_padding, if (landscape) keyboardBottomPaddingLandscape else keyboardBottomPadding,
            bottomPaddingRange)
    }
}

@Composable
internal fun AppPrefs.Keyboard.Group(title: Int?, vararg fields: ManagedPreference<*>) {
    if (title != null) SectionHeader(stringResource(title))
    val rows = managedPreferencesUi.associateBy { it.key }
    ManagedSettings(this, fields.mapNotNull { rows[it.key] })
}
