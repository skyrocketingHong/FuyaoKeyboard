// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.*
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference

@Composable
internal fun FeedbackOptions(prefs: AppPrefs.Keyboard) {
    DisposableEffect(Unit) {
        InputFeedbacks.acquireHaptics()
        onDispose { InputFeedbacks.releaseHaptics() }
    }
    rememberPreferenceRevision(prefs)
    val mode = prefs.hapticOnKeyPress.getValue()
    val engine = prefs.hapticEngine.getValue()
    val tuning = prefs.haptics
    var expanded by rememberSaveable { mutableStateOf(false) }
    val view = LocalView.current
    var preview by remember(tuning, engine, mode) { mutableStateOf<HapticRequest?>(null) }
    val keyboard by InputFeedbacks.lastKeyboardRequest.collectAsStateWithLifecycle()
    val presets = listOf(KeyHaptics.Light, KeyHaptics.Soft, KeyHaptics.Crisp, KeyHaptics.Default)
    val labels = listOf(R.string.haptic_light, R.string.haptic_soft, R.string.haptic_crisp,
        R.string.system_default, R.string.haptic_custom).map { stringResource(it) }
    SettingsGroup {
        OverlayDropdownPreference(
            title = stringResource(R.string.button_haptic_feedback),
            items = InputFeedbacks.InputFeedbackMode.entries.map { stringResource(it.stringRes) },
            selectedIndex = mode.ordinal,
            onSelectedIndexChange = { prefs.hapticOnKeyPress.setValue(InputFeedbacks.InputFeedbackMode.entries[it]) }
        )
        if (mode != InputFeedbacks.InputFeedbackMode.Disabled) {
            OverlayDropdownPreference(
                title = stringResource(R.string.haptic_engine),
                items = HapticEngine.entries.map { stringResource(it.stringRes) },
                selectedIndex = engine.ordinal,
                onSelectedIndexChange = { prefs.hapticEngine.setValue(HapticEngine.entries[it]) }
            )
            OverlayDropdownPreference(
                title = stringResource(R.string.haptic_preset), items = labels,
                selectedIndex = presets.indexOf(tuning).takeIf { it >= 0 } ?: labels.lastIndex,
                onSelectedIndexChange = { index ->
                    val selected = presets.getOrNull(index)
                    if (selected == null) expanded = true else prefs.haptics = selected
                }
            )
        }
    }
    if (mode != InputFeedbacks.InputFeedbackMode.Disabled) {
        SettingsGroup {
            Row(Modifier.padding(16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(stringResource(R.string.haptic_preview), modifier = Modifier.weight(1f),
                    onClick = { preview = InputFeedbacks.preview(view, false) })
                TextButton(stringResource(R.string.haptic_preview_hold), modifier = Modifier.weight(1f),
                    onClick = { preview = InputFeedbacks.preview(view, true) })
            }
        }
        SettingsGroup {
            SettingsAction(if (expanded) R.string.haptic_collapse else R.string.haptic_tune) {
                expanded = !expanded
            }
            AnimatedVisibility(expanded, enter = expandVertically(tween(220)), exit = shrinkVertically(tween(160))) {
                Column {
                    preview?.let { Receipt(R.string.haptic_preview_request, it) }
                    keyboard?.let { Receipt(R.string.haptic_keyboard_request, it) }
                    NumberSetting(stringResource(R.string.haptic_press_ms), tuning.pressMs,
                        KeyHaptics.Light.pressMs, 0, 100, "ms", zeroLabel = R.string.system_default) { prefs.haptics = tuning.copy(pressMs = it) }
                    if (tuning.pressMs > 0) NumberSetting(stringResource(R.string.haptic_press_strength),
                        tuning.pressAmplitude, KeyHaptics.Light.pressAmplitude, 0, 255, zeroLabel = R.string.default_) {
                        prefs.haptics = tuning.copy(pressAmplitude = it)
                    }
                    NumberSetting(stringResource(R.string.haptic_hold_ms), tuning.holdMs,
                        KeyHaptics.Light.holdMs, 0, 100, "ms", zeroLabel = R.string.system_default) { prefs.haptics = tuning.copy(holdMs = it) }
                    if (tuning.holdMs > 0) NumberSetting(stringResource(R.string.haptic_hold_strength),
                        tuning.holdAmplitude, KeyHaptics.Light.holdAmplitude, 0, 255, zeroLabel = R.string.default_) {
                        prefs.haptics = tuning.copy(holdAmplitude = it)
                    }
                    if (engine == HapticEngine.RichTap && (tuning.pressMs > 0 || tuning.holdMs > 0)) {
                        NumberSetting(stringResource(R.string.haptic_frequency), tuning.frequency,
                            KeyHaptics.Light.frequency, 0, 100) { prefs.haptics = tuning.copy(frequency = it) }
                    }
                }
            }
        }
        prefs.Group(null, prefs.hapticOnKeyUp, prefs.hapticOnRepeat)
    }
    prefs.Group(R.string.button_sound, prefs.soundOnKeyPress, prefs.soundOnKeyPressVolume)
}

@Composable
private fun Receipt(label: Int, request: HapticRequest) {
    val path = stringResource(when (request.route) {
        HapticRoute.Disabled -> R.string.disabled
        HapticRoute.SystemDisabled -> R.string.haptic_system_disabled
        HapticRoute.Muted -> R.string.haptic_muted
        HapticRoute.HyperOs -> R.string.haptic_native
        HapticRoute.Predefined -> R.string.haptic_predefined
        HapticRoute.Platform -> R.string.haptic_platform
        HapticRoute.Android -> R.string.haptic_android
        HapticRoute.RichTap -> R.string.haptic_hyperos
        HapticRoute.Unavailable -> R.string.haptic_unavailable
    })
    val pulse = request.pulse
    val detail = if (pulse == null) path else {
        val strength = if (pulse.amplitude == 0) stringResource(R.string.system_default) else pulse.amplitude.toString()
        val values = stringResource(R.string.haptic_parameters, pulse.duration, strength)
        val frequency = if (request.route == HapticRoute.RichTap) "   HE ${pulse.frequency}" else ""
        "$path\n$values$frequency"
    }
    BasicComponent(title = stringResource(label), summary = detail)
}
