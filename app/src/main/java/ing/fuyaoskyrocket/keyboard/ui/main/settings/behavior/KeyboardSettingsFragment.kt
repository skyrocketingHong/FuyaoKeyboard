// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.HapticEngine
import ing.fuyaoskyrocket.keyboard.data.InputFeedbacks
import ing.fuyaoskyrocket.keyboard.data.KeyHaptics
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceFragment
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceProvider
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedSettings
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingSlider
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsHaptics
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader

class KeyboardSettingsFragment : ManagedPreferenceFragment(AppPrefs.getInstance().keyboard) {
    private val prefs = AppPrefs.getInstance().keyboard

    @Composable
    override fun Preferences() {
        with(prefs) {
            val groups = remember {
                mapOf(
                    R.string.keys_group to listOf(showLangSwitchKey, langSwitchKeyBehavior,
                        showVoiceInputButton, preferredVoiceInput, toolbarNumRowOnPassword),
                    R.string.appearance_group to listOf(keepLettersUppercase, popupOnKeyPress,
                        expandToolbarByDefault, inlineSuggestions, horizontalCandidateStyle,
                        expandedCandidateStyle, expandedCandidateGridSpanCount),
                    R.string.layout_group to listOf(keyboardHeightPercent, keyboardSidePadding,
                        keyboardBottomPadding, expandKeypressArea, focusChangeResetKeyboard),
                    R.string.shortcuts_group to listOf(swipeSymbolDirection, spaceSwipeMoveCursor,
                        spaceKeyLongPressBehavior, longPressDelay),
                    R.string.taps_group to listOf(hapticOnKeyPress)
                ).mapValues { (_, entries) ->
                    entries.map { pref -> managedPreferencesUi.first { it.key == pref.key } }
                }
            }
            groups.forEach { (title, entries) ->
                Column {
                    SectionHeader(stringResource(title))
                    ManagedSettings(prefs, entries)
                }
            }
            HapticOptions(prefs)
            ManagedSettings(prefs, managedPreferencesUi.filter {
                it.key == soundOnKeyPress.key || it.key == soundOnKeyPressVolume.key
            })
        }
    }
}

@Composable
private fun HapticOptions(prefs: AppPrefs.Keyboard) {
    var enabled by remember { mutableStateOf(prefs.hapticOnKeyPress.getValue()) }
    var engine by remember { mutableStateOf(prefs.hapticEngine.getValue()) }
    var tuning by remember { mutableStateOf(prefs.haptics) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val view = LocalView.current
    var fallback by remember { mutableStateOf(false) }
    DisposableEffect(prefs) {
        val listener = ManagedPreferenceProvider.OnChangeListener {
            enabled = prefs.hapticOnKeyPress.getValue()
            engine = prefs.hapticEngine.getValue()
            tuning = prefs.haptics
        }
        prefs.registerOnChangeListener(listener)
        onDispose { prefs.unregisterOnChangeListener(listener) }
    }
    if (enabled == InputFeedbacks.InputFeedbackMode.Disabled) return
    fun preview(hold: Boolean) {
        InputFeedbacks.syncSystemPrefs()
        InputFeedbacks.hapticFeedback(view, longPress = hold)
        fallback = engine == HapticEngine.HyperOS && !HyperOsHaptics.available
    }
    SettingsGroup {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(stringResource(R.string.haptic_engine), style = MaterialTheme.typography.titleMedium)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                HapticEngine.entries.forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = engine == option,
                        shape = SegmentedButtonDefaults.itemShape(index, HapticEngine.entries.size),
                        onClick = {
                            prefs.hapticEngine.setValue(option)
                            preview(false)
                        }
                    ) { Text(stringResource(option.stringRes)) }
                }
            }
            if (engine == HapticEngine.HyperOS && (fallback || !HyperOsHaptics.available)) {
                Text(stringResource(R.string.haptic_fallback), style = MaterialTheme.typography.bodyMedium)
            }
            Text(stringResource(R.string.haptic_preset), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    R.string.haptic_light to KeyHaptics.Light, R.string.haptic_soft to KeyHaptics.Soft,
                    R.string.haptic_crisp to KeyHaptics.Crisp, R.string.system_default to KeyHaptics.Default
                ).forEach { (label, preset) ->
                    FilterChip(tuning == preset, onClick = {
                        prefs.haptics = preset
                        preview(false)
                    }, label = { Text(stringResource(label)) })
                }
            }
            FlowRow {
                TextButton(onClick = { preview(false) }) { Text(stringResource(R.string.haptic_preview)) }
                TextButton(onClick = { preview(true) }) { Text(stringResource(R.string.haptic_preview_hold)) }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.haptic_collapse else R.string.haptic_tune))
                }
            }
            AnimatedVisibility(expanded) {
                Column {
                    val system = stringResource(R.string.system_default)
                    @Composable
                    fun control(label: Int, value: Int, max: Int, unit: String = "", change: (Int) -> KeyHaptics) {
                        val display = if (value == 0 && label != R.string.haptic_frequency) system else "$value$unit"
                        SettingSlider(stringResource(label), display, value, 0, max, 1) {
                            prefs.haptics = change(it)
                        }
                    }
                    control(R.string.haptic_press_ms, tuning.pressMs, 100, " ms") { tuning.copy(pressMs = it) }
                    if (tuning.pressMs > 0) control(R.string.haptic_press_strength, tuning.pressAmplitude, 255) {
                        tuning.copy(pressAmplitude = it)
                    }
                    control(R.string.haptic_hold_ms, tuning.holdMs, 100, " ms") { tuning.copy(holdMs = it) }
                    if (tuning.holdMs > 0) control(R.string.haptic_hold_strength, tuning.holdAmplitude, 255) {
                        tuning.copy(holdAmplitude = it)
                    }
                    if (engine == HapticEngine.HyperOS && (tuning.pressMs > 0 || tuning.holdMs > 0)) {
                        control(R.string.haptic_frequency, tuning.frequency, 100) { tuning.copy(frequency = it) }
                    }
                }
            }
        }
    }
    ManagedSettings(prefs, prefs.managedPreferencesUi.filter {
        it.key == prefs.hapticOnKeyUp.key || it.key == prefs.hapticOnRepeat.key
    })
}
