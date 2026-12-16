// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import ing.fuyaoskyrocket.ui.component.*
import ing.fuyaoskyrocket.ui.FuyaoTabs
import ing.fuyaoskyrocket.ui.LocalAppMotionEnabled
import ing.fuyaoskyrocket.ui.app.LocalTabAnimation
import ing.fuyaoskyrocket.ui.component.FuyaoPager
import ing.fuyaoskyrocket.ui.component.FuyaoScrollEdge
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.launch
import androidx.compose.runtime.produceState
import ing.fuyaoskyrocket.keyboard.rime.RimeRepository
import ing.fuyaoskyrocket.keyboard.rime.RimeMenuSwitch
import kotlinx.coroutines.CancellationException

import androidx.compose.ui.platform.LocalLayoutDirection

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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedSettings
import ing.fuyaoskyrocket.keyboard.data.prefs.NumberSetting
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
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
import ing.fuyaoskyrocket.keyboard.ui.compose.centeredPadding
import ing.fuyaoskyrocket.keyboard.ui.compose.pageDrag
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.BackgroundOptions
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.KeycapOptions
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.KeyboardPreview
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.PreviewBar
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.SymbolLabelOptions
import ing.fuyaoskyrocket.keyboard.input.voice.voicePrefs
import ing.fuyaoskyrocket.keyboard.input.voice.waveStyle
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.ExpandedCandidateStyle
import ing.fuyaoskyrocket.keyboard.input.candidates.floating.FloatingCandidatesMode
import ing.fuyaoskyrocket.alwave.view.CapsuleSpectrumView
import ing.fuyaoskyrocket.keyboard.ui.main.settings.theme.ThemeOptions
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim

private enum class KeyboardTab(val label: Int) {
    Style(R.string.theme), Background(R.string.tab_background), Keycaps(R.string.tab_keycaps),
    Keys(R.string.tab_type), Layout(R.string.layout_group), Dock(R.string.keyboard_dock),
    Toolbar(R.string.tab_toolbar), Buttons(R.string.toolbar_icons),
    Preedit(R.string.preedit_title), Candidates(R.string.candidate_strip_preview),
    Expanded(R.string.candidate_table_preview), Index(R.string.tab_candidate_index),
    Picker(R.string.emoji_and_symbols), Spectrum(R.string.spectrum_tab), LiveSpectrum(R.string.spectrum_live),
    Floating(R.string.candidates_window)
}

class KeyboardSettingsFragment : ComposeFragment(R.string.keyboard_settings) {
    @Composable
    override fun Content() {
        val app = AppPrefs.getInstance()
        rememberPreferenceRevision(app.candidates)
        val tabs = KeyboardTab.entries.filter {
            it != KeyboardTab.Floating || app.candidates.mode.getValue() != FloatingCandidatesMode.Disabled
        }
        var selection by rememberSaveable { mutableStateOf(KeyboardTab.Style) }
        val pager = rememberPagerState(initialPage = tabs.indexOf(selection).coerceAtLeast(0)) { tabs.size }
        val tab = tabs.getOrElse(pager.settledPage) { KeyboardTab.Style }
        val scope = rememberCoroutineScope()
        val motion = LocalAppMotionEnabled.current
        val animation = LocalTabAnimation.current
        var sizeDraft by remember(tab, LocalConfiguration.current.orientation) {
            mutableStateOf<KeyboardSizeDraft?>(null)
        }
        var preeditDraft by remember(tab, LocalConfiguration.current.orientation) {
            mutableStateOf<PreeditStyle?>(null)
        }
        val scrollStates = rememberSaveableStateHolder()
        var wave by remember { mutableStateOf<CapsuleSpectrumView?>(null) }
        var waveDraft by remember(tab) { mutableStateOf<Pair<ManagedPreference.PInt, Int>?>(null) }
        val waveRevision = rememberPreferenceRevision(voicePrefs)
        val waveFields = if (tab == KeyboardTab.LiveSpectrum) voicePrefs.inlineWave else voicePrefs.panelWave
        val style = remember(waveRevision, waveDraft, waveFields) { waveFields.waveStyle(waveDraft) }
        var expandedPreview by rememberSaveable { mutableStateOf(false) }
        var numeric by rememberSaveable { mutableStateOf(false) }
        val switches by produceState(emptyList<RimeMenuSwitch>(), tab == KeyboardTab.Buttons) {
            if (tab == KeyboardTab.Buttons || app.keyboard.toolbarActions.getValue().any { it.option != null }) {
                try {
                    value = RimeRepository.toolbarOptions()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    value = emptyList()
                }
            }
        }
        val previewBar = when (tab) {
            KeyboardTab.Keys, KeyboardTab.Picker -> if (numeric) PreviewBar.Numbers else PreviewBar.Letters
            KeyboardTab.Spectrum -> PreviewBar.Spectrum
            KeyboardTab.LiveSpectrum -> PreviewBar.LiveSpectrum
            KeyboardTab.Toolbar, KeyboardTab.Buttons -> PreviewBar.Toolbar
            KeyboardTab.Preedit, KeyboardTab.Candidates -> PreviewBar.Candidates
            KeyboardTab.Expanded -> PreviewBar.Expanded
            KeyboardTab.Index -> if (expandedPreview) PreviewBar.Expanded else PreviewBar.Candidates
            else -> PreviewBar.Default
        }
        val pages = KeyboardTab.entries.map { rememberScrollState() }
        val active = pages[tab.ordinal]
        SettingsScaffold(fixedPreview = true, scrollState = active, contentWidth = Dp.Infinity) { insets ->
            val direction = LocalLayoutDirection.current
            val bottom = insets.calculateBottomPadding()
            BoxWithConstraints(Modifier.fillMaxSize().padding(top = insets.calculateTopPadding())
                .consumeWindowInsets(insets), contentAlignment = Alignment.TopCenter) {
                val wide = maxWidth >= 640.dp && (maxWidth > maxHeight || maxWidth >= 900.dp)
                val safe = if (wide) insets else centeredPadding(insets, maxWidth, 720.dp)
                val start = safe.calculateStartPadding(direction)
                val end = safe.calculateEndPadding(direction)
                val controlsStart = if (wide) 0.dp else start
                val previewHeight = ((maxHeight - bottom) * 0.36f).coerceIn(0.dp, 284.dp)
                @Composable
                fun Controls(modifier: Modifier) {
                    val density = LocalDensity.current
                    var barPixels by remember { mutableIntStateOf(0) }
                    val tabHeight = if (barPixels == 0) 48.dp else with(density) { barPixels.toDp() }
                    Box(modifier) {
                        FuyaoPager(pager, onSettled = { index -> tabs.getOrNull(index)?.let { selection = it } }) { index ->
                            val page = tabs[index]
                            scrollStates.SaveableStateProvider(page.name) {
                                val scroll = pages[page.ordinal]
                                Column(Modifier.fillMaxSize().FuyaoScrollEdge(tabHeight, scroll)
                                    .verticalScroll(scroll, overscrollEffect = null)
                                    .padding(start = controlsStart, end = end, top = tabHeight + 6.dp, bottom = bottom + 12.dp)) {
                                    val preview: (KeyboardSizeDraft?) -> Unit = { sizeDraft = it }
                                    when (page) {
                                        KeyboardTab.Style -> ThemeOptions { navigateWithAnim(SettingsRoute.ClassicThemes) }
                                        KeyboardTab.Background -> BackgroundOptions()
                                        KeyboardTab.Keycaps -> KeycapOptions()
                                        KeyboardTab.Keys -> with(app.keyboard) {
                                            FuyaoTabs(
                                                titles = listOf(stringResource(R.string.preview_letters), stringResource(R.string.preview_numbers)),
                                                selected = if (numeric) 1 else 0,
                                                onSelect = { numeric = it == 1 },
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                                            )
                                            Group(null, useSystemFont, keyLabelPercent, keyHintPercent, preview = preview)
                                            rememberPreferenceRevision(this)
                                            if (useSystemFont.getValue()) FallbackOptions()
                                            Group(R.string.keys_group, keepLettersUppercase, showLangSwitchKey)
                                            SymbolLabelOptions()
                                        }
                                        KeyboardTab.Picker -> with(app.keyboard) {
                                            Group(null, pickerItemScale, gridWidth, gridRows.first, preview = preview)
                                        }
                                        KeyboardTab.Dock -> with(app.keyboard) {
                                            Group(null, customDock, dockIconSize, dockSide, dockHeight.first, preview = preview)
                                        }
                                        KeyboardTab.Layout -> with(app.keyboard) {
                                            LayoutSizeOptions(landscape = false, preview)
                                            LayoutSizeOptions(landscape = true, preview)
                                        }
                                        KeyboardTab.Toolbar -> ToolbarOptions(preview)
                                        KeyboardTab.Buttons -> ToolbarButtons(scroll, switches)
                                        KeyboardTab.Preedit -> PreeditOptions { preeditDraft = it }
                                        KeyboardTab.Candidates -> with(app.keyboard) {
                                            Group(null, softCandidateFontSize, candidateInset, candidateSidePadding,
                                                candidateCorner, horizontalCandidateStyle, preview = preview)
                                        }
                                        KeyboardTab.Expanded -> with(app.keyboard) {
                                            rememberPreferenceRevision(this)
                                            val grid = expandedCandidateStyle.getValue() == ExpandedCandidateStyle.Grid
                                            Group(null, *listOfNotNull(expandedCandidateStyle, candidateRowHeight,
                                                expandedCandidateGridSpanCount.takeIf { grid }).toTypedArray(), preview = preview)
                                        }
                                        KeyboardTab.Index -> with(app.keyboard) {
                                            FuyaoTabs(
                                                titles = listOf(stringResource(R.string.candidate_strip_preview), stringResource(R.string.candidate_table_preview)),
                                                selected = if (expandedPreview) 1 else 0,
                                                onSelect = { expandedPreview = it == 1 },
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                                            )
                                            rememberPreferenceRevision(this)
                                            val indexFields = if (showCandidateIndex.getValue()) listOf(
                                                candidateIndexStyle, candidateIndexFontSize, candidateIndexGap,
                                                candidateIndexOffset, candidateIndexOpacity
                                            ) else emptyList()
                                            Group(null, showCandidateIndex, *indexFields.toTypedArray(), preview = preview)
                                        }
                                        KeyboardTab.Floating -> with(app.candidates) {
                                            ManagedSettings(this, managedPreferencesUi.filter { it.key != mode.key })
                                        }
                                        KeyboardTab.Spectrum, KeyboardTab.LiveSpectrum -> if (tab == page) {
                                            waveFields.SpectrumOptions(wave, style) { waveDraft = it }
                                        }
                                    }
                                }
                            }
                        }
                        FuyaoTabs(tabs.map { stringResource(it.label) }, pager.currentPage.coerceIn(tabs.indices),
                            { index ->
                                scope.launch {
                                    if (motion) pager.animateScrollToPage(index, animationSpec = animation.spec)
                                    else pager.scrollToPage(index)
                                }
                            }, Modifier.fillMaxWidth().pageDrag(active)
                                .padding(start = controlsStart + 12.dp, end = end + 12.dp)
                                .onSizeChanged { barPixels = it.height })
                    }
                }

                if (wide) {
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        KeyboardPreview(Modifier.weight(1f).fillMaxHeight().pageDrag(active).padding(start = start, bottom = bottom).padding(12.dp),
                            previewBar, sizeDraft, preeditDraft, style, switches) { wave = it }
                        Controls(Modifier.weight(1.1f).fillMaxHeight())
                    }
                } else {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        KeyboardPreview(
                            Modifier.fillMaxWidth().height(previewHeight).pageDrag(active)
                                .padding(start = start, end = end).padding(horizontal = 12.dp, vertical = 6.dp),
                            previewBar, sizeDraft, preeditDraft, style, switches
                        ) { wave = it }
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
        FuyaoSwitchPreference(
            title = stringResource(R.string.auto_avoid_bottom_bar),
            checked = avoid, onChange = { ignore.setValue(!it) }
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
internal fun AppPrefs.Keyboard.Group(title: Int?, vararg fields: ManagedPreference<*>,
    preview: ((KeyboardSizeDraft?) -> Unit)? = null
) {
    if (title != null) SectionHeader(stringResource(title))
    val rows = managedPreferencesUi.associateBy { it.key }
    ManagedSettings(this, fields.mapNotNull { rows[it.key] }) { field, value ->
        preview?.invoke(value?.let { KeyboardSizeDraft(field, it) })
    }
}
