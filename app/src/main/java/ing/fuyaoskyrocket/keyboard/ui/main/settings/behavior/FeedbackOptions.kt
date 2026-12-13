// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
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
    val preset = prefs.richTapPreset.getValue()
    val tuning = prefs.haptics
    val custom = prefs.customIntensity.getValue()
    val press = prefs.pressPercent.getValue()
    val hold = prefs.holdPercent.getValue()
    val enabled = mode != InputFeedbacks.InputFeedbackMode.Disabled
    val capabilities = remember { InputFeedbacks.capabilities() }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val view = LocalView.current
    var preview by remember { mutableStateOf<HapticRequest?>(null) }
    val keyboard by InputFeedbacks.lastKeyboardRequest.collectAsStateWithLifecycle()

    SettingsGroup {
        OverlayDropdownPreference(
            title = stringResource(R.string.button_haptic_feedback),
            items = InputFeedbacks.InputFeedbackMode.entries.map { stringResource(it.stringRes) },
            selectedIndex = mode.ordinal,
            onSelectedIndexChange = { prefs.hapticOnKeyPress.setValue(InputFeedbacks.InputFeedbackMode.entries[it]) }
        )
        AnimatedVisibility(enabled) {
            Column(Modifier.animateContentSize(tween(180))) {
                OverlayDropdownPreference(
                    title = stringResource(R.string.haptic_engine),
                    items = HapticEngine.entries.map { stringResource(it.stringRes) },
                    selectedIndex = engine.ordinal,
                    onSelectedIndexChange = { prefs.hapticEngine.setValue(HapticEngine.entries[it]) }
                )
                key(engine) {
                    when (engine) {
                        HapticEngine.Automatic, HapticEngine.HyperOsSystem -> when {
                            capabilities.intensity -> NativeStrength(prefs, custom, press, hold)
                            engine == HapticEngine.HyperOsSystem && !capabilities.native ->
                                BasicComponent(title = stringResource(R.string.haptic_no_native))
                            capabilities.native -> BasicComponent(title = stringResource(R.string.haptic_no_intensity))
                        }
                        HapticEngine.RichTap -> if (capabilities.richTap) {
                            OverlayDropdownPreference(
                                title = stringResource(R.string.haptic_preset),
                                items = RichTapPreset.entries.map { stringResource(it.stringRes) },
                                selectedIndex = preset.ordinal,
                                onSelectedIndexChange = { prefs.richTapPreset.setValue(RichTapPreset.entries[it]) }
                            )
                            PulseControls(prefs, tuning, richTap = true, amplitude = true)
                        } else BasicComponent(title = stringResource(R.string.haptic_no_richtap))
                        HapticEngine.AndroidCustom -> if (capabilities.vibrator) {
                            PulseControls(prefs, tuning, richTap = false, amplitude = capabilities.amplitude)
                        } else BasicComponent(title = stringResource(R.string.haptic_no_custom))
                        HapticEngine.AndroidSystem -> Unit
                    }
                }
            }
        }
    }
    if (enabled) {
        prefs.Group(null, prefs.hapticOnKeyUp, prefs.hapticOnRepeat)
        SettingsGroup {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(stringResource(R.string.haptic_preview), modifier = Modifier.weight(1f),
                    onClick = { preview = InputFeedbacks.preview(view, false) })
                TextButton(stringResource(R.string.haptic_preview_hold), modifier = Modifier.weight(1f),
                    onClick = { preview = InputFeedbacks.preview(view, true) })
            }
            TextButton(stringResource(if (expanded) R.string.haptic_collapse else R.string.haptic_tune),
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                onClick = { expanded = !expanded })
            AnimatedVisibility(expanded) {
                Column {
                    preview?.let { Receipt(R.string.haptic_preview_request, it) }
                    keyboard?.let { Receipt(R.string.haptic_keyboard_request, it) }
                    CapabilitySummary(capabilities)
                }
            }
        }
    }
    prefs.Group(R.string.button_sound, prefs.soundOnKeyPress, prefs.soundOnKeyPressVolume)
}

@Composable
private fun NativeStrength(prefs: AppPrefs.Keyboard, custom: Boolean, press: Int, hold: Int) {
    OverlayDropdownPreference(
        title = stringResource(R.string.haptic_strength),
        items = listOf(stringResource(R.string.following_system_settings), stringResource(R.string.haptic_custom)),
        selectedIndex = if (custom) 1 else 0,
        onSelectedIndexChange = { prefs.customIntensity.setValue(it == 1) }
    )
    if (custom) {
        NumberSetting(stringResource(R.string.haptic_press_strength), press,
            prefs.pressPercent.defaultValue, 0, 100, "%", onChange = prefs.pressPercent::setValue)
        NumberSetting(stringResource(R.string.haptic_hold_strength), hold,
            prefs.holdPercent.defaultValue, 0, 100, "%", onChange = prefs.holdPercent::setValue)
    }
}

@Composable
private fun PulseControls(prefs: AppPrefs.Keyboard, tuning: KeyHaptics, richTap: Boolean, amplitude: Boolean) {
    val defaults = KeyHaptics.Light
    NumberSetting(stringResource(R.string.haptic_press_ms), tuning.pressMs,
        defaults.pressMs, 0, 100, "ms", zeroLabel = R.string.system_default) {
        prefs.haptics = tuning.copy(pressMs = it)
    }
    if (tuning.pressMs > 0 && amplitude) {
        NumberSetting(stringResource(R.string.haptic_press_strength), tuning.pressAmplitude,
            defaults.pressAmplitude, 0, 255) { prefs.haptics = tuning.copy(pressAmplitude = it) }
    }
    NumberSetting(stringResource(R.string.haptic_hold_ms), tuning.holdMs,
        defaults.holdMs, 0, 100, "ms", zeroLabel = R.string.system_default) {
        prefs.haptics = tuning.copy(holdMs = it)
    }
    if (tuning.holdMs > 0 && amplitude) {
        NumberSetting(stringResource(R.string.haptic_hold_strength), tuning.holdAmplitude,
            defaults.holdAmplitude, 0, 255) { prefs.haptics = tuning.copy(holdAmplitude = it) }
    }
    if (richTap && (tuning.pressMs > 0 || tuning.holdMs > 0)) {
        NumberSetting(stringResource(R.string.haptic_frequency), tuning.frequency,
            defaults.frequency, 0, 100) { prefs.haptics = tuning.copy(frequency = it) }
    }
}

@Composable
private fun CapabilitySummary(caps: InputFeedbacks.Capabilities) {
    val available = stringResource(R.string.haptic_available)
    val unavailable = stringResource(R.string.haptic_unsupported)
    fun status(value: Boolean) = if (value) available else unavailable
    val summary = listOf(
        stringResource(R.string.haptic_linear) to status(caps.linear),
        "HapticFeedbackUtil" to status(caps.touchApi),
        stringResource(R.string.haptic_keyboard_preset) to (caps.keyboardId?.toString() ?: unavailable),
        stringResource(R.string.haptic_native_strength) to status(caps.intensity),
        "RichTap (USAGE_TOUCH)" to status(caps.richTap)
    ).joinToString("\n") { (name, value) -> "$name  $value" }
    BasicComponent(title = stringResource(R.string.haptic_capabilities), summary = summary)
}

@Composable
private fun Receipt(label: Int, request: HapticRequest) {
    val path = stringResource(when (request.route) {
        HapticRoute.Disabled -> R.string.disabled
        HapticRoute.SystemDisabled -> R.string.haptic_system_disabled
        HapticRoute.Muted -> R.string.haptic_muted
        HapticRoute.HyperOs -> R.string.haptic_native_keyboard
        HapticRoute.Predefined -> R.string.haptic_predefined
        HapticRoute.Platform -> R.string.haptic_platform
        HapticRoute.Android -> R.string.haptic_android
        HapticRoute.RichTap -> R.string.haptic_hyperos
        HapticRoute.Unavailable -> R.string.haptic_unavailable
    })
    val reason = when (request.fallback) {
        HapticFallback.Intensity -> R.string.haptic_no_intensity
        HapticFallback.HyperOs -> R.string.haptic_no_native
        HapticFallback.RichTap -> R.string.haptic_no_richtap
        HapticFallback.Platform -> R.string.haptic_no_platform
        HapticFallback.Custom -> R.string.haptic_no_custom
        null -> null
    }
    val lines = mutableListOf(path)
    request.percent?.let { lines += stringResource(R.string.haptic_native_strength) + " $it%" }
    request.pulse?.let { pulse ->
        val strength = if (pulse.amplitude < 0) stringResource(R.string.system_default) else pulse.amplitude.toString()
        lines += stringResource(R.string.haptic_parameters, pulse.duration, strength)
        if (request.route == HapticRoute.RichTap) lines += "HE " + pulse.frequency
    }
    if (request.effectId != null || request.pulse != null) {
        lines += listOfNotNull(request.effectId?.let { "ID $it" }, "USAGE_TOUCH").joinToString("   ")
    }
    if (reason != null) lines += stringResource(reason)
    BasicComponent(title = stringResource(label), summary = lines.joinToString("\n"))
}
