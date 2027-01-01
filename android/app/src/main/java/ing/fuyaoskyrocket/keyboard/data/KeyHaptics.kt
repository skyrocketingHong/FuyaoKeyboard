// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import android.view.HapticFeedbackConstants
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum

enum class HapticEngine(override val stringRes: Int) : ManagedPreferenceEnum {
    Automatic(R.string.automatic),
    HyperOsSystem(R.string.haptic_native),
    RichTap(R.string.haptic_hyperos),
    AndroidSystem(R.string.haptic_platform),
    AndroidCustom(R.string.haptic_android);

    companion object {
        fun fromStored(value: String?): HapticEngine = when (value) {
            "Android" -> AndroidCustom
            "HyperOS" -> RichTap
            else -> entries.firstOrNull { it.name == value } ?: Automatic
        }
    }
}

internal enum class RichTapPreset(override val stringRes: Int, val tuning: KeyHaptics?) : ManagedPreferenceEnum {
    Light(R.string.haptic_light, KeyHaptics.Light),
    Soft(R.string.haptic_soft, KeyHaptics.Soft),
    Crisp(R.string.haptic_crisp, KeyHaptics.Crisp),
    Custom(R.string.haptic_custom, null);

    companion object {
        fun matching(value: KeyHaptics) = entries.firstOrNull { it.tuning == value } ?: Custom
    }
}

internal enum class KeyFeedbackEvent(val viewFeedback: Int) {
    Press(HapticFeedbackConstants.KEYBOARD_PRESS),
    Hold(HapticFeedbackConstants.LONG_PRESS),
    Release(HapticFeedbackConstants.KEYBOARD_RELEASE),
    Repeat(HapticFeedbackConstants.KEYBOARD_PRESS);

    companion object {
        fun preview(longPress: Boolean) = if (longPress) Hold else Press
    }
}

/** Keyboard and preview receipts describe the request only. No key or editor data is retained. */
internal enum class HapticRoute {
    Disabled, SystemDisabled, Muted, HyperOs, Platform, Predefined, Android, RichTap, Unavailable
}

internal enum class HapticFallback { RichTap, HyperOs, Intensity, Platform, Custom }

internal data class HapticRequest(
    val route: HapticRoute,
    val pulse: KeyPulse? = null,
    val percent: Int? = null,
    val effectId: Int? = null,
    val fallback: HapticFallback? = null
)

// An explicit system opt-out is final, even if another switch is on or a backend declines.
internal fun systemKeyHapticsEnabled(keyboard: Int, touch: Int, intensity: Int = -1): Boolean =
    keyboard != 0 && touch != 0 && intensity != 0

internal inline fun dispatchHaptic(
    engine: HapticEngine,
    mode: InputFeedbacks.InputFeedbackMode,
    systemEnabled: Boolean,
    event: KeyFeedbackEvent,
    tuning: () -> KeyHaptics,
    percent: Int?,
    richTapAvailable: () -> Boolean,
    richTap: (KeyPulse) -> Boolean,
    native: (Int?) -> Int?,
    platform: () -> Boolean,
    predefined: () -> Int?,
    android: (KeyPulse) -> KeyPulse?,
    scaled: (Int) -> HapticRequest? = { null }
): HapticRequest {
    if (mode == InputFeedbacks.InputFeedbackMode.Disabled) return HapticRequest(HapticRoute.Disabled)
    if (!systemEnabled) return HapticRequest(HapticRoute.SystemDisabled)

    var fallback: HapticFallback? = null
    val customPulse = engine == HapticEngine.RichTap || engine == HapticEngine.AndroidCustom
    val hold = event == KeyFeedbackEvent.Hold
    val up = event == KeyFeedbackEvent.Release
    val pulse = if (customPulse) tuning().pulse(hold, up) else null
    // A legacy zero duration requests the system preset. Zero strength on a pulse is silence.
    if (pulse != null && pulse.duration > 0) {
        if (pulse.amplitude == 0) return HapticRequest(HapticRoute.Muted)
        if (engine == HapticEngine.AndroidCustom) {
            android(pulse)?.let { return HapticRequest(HapticRoute.Android, it) }
            fallback = HapticFallback.Custom
        } else {
            val he = pulse.copy(duration = pulse.duration.coerceAtLeast(4))
            if (richTapAvailable() && richTap(he)) return HapticRequest(HapticRoute.RichTap, he)
            fallback = HapticFallback.RichTap
        }
    }

    if (engine == HapticEngine.Automatic || engine == HapticEngine.HyperOsSystem ||
        engine == HapticEngine.RichTap) {
        // A RichTap fallback never inherits hidden custom intensity settings.
        if (engine != HapticEngine.RichTap && percent != null) {
            if (percent <= 0) return HapticRequest(HapticRoute.Muted)
            // A vendor preset may acknowledge a request but ignore its scale.
            scaled(percent.coerceAtMost(100))?.let { return it }
            native(percent)?.let {
                return HapticRequest(HapticRoute.HyperOs, percent = percent, effectId = it)
            }
            fallback = HapticFallback.Intensity
        }
        native(null)?.let {
            return HapticRequest(HapticRoute.HyperOs, effectId = it, fallback = fallback)
        }
        fallback = HapticFallback.HyperOs
    }

    if (platform()) return HapticRequest(HapticRoute.Platform, fallback = fallback)
    predefined()?.let {
        return HapticRequest(HapticRoute.Predefined, effectId = it, fallback = HapticFallback.Platform)
    }
    // Do not retry a rejected one-shot or apply hidden duration settings in automatic mode.
    if (engine != HapticEngine.AndroidCustom || pulse?.duration == 0) {
        android(KeyHaptics.Light.pulse(hold, up))?.let {
            return HapticRequest(HapticRoute.Android, it, fallback = HapticFallback.Platform)
        }
    }
    return HapticRequest(HapticRoute.Unavailable, fallback = fallback)
}

internal fun scaledTouchPulse(percent: Int, event: KeyFeedbackEvent): KeyPulse {
    val amplitude = (percent.coerceIn(0, 100) * 255 + 50) / 100
    val hold = event == KeyFeedbackEvent.Hold
    return KeyHaptics(9, amplitude, 16, amplitude, 0).pulse(hold, event == KeyFeedbackEvent.Release)
}

internal data class KeyPulse(val duration: Int, val amplitude: Int, val frequency: Int) {
    // HE 1.0 uses relative times in ms and frequency in vendor units, not Hz.
    fun richTapPattern(): String {
        val end = duration.coerceIn(4, 100)
        val peak = (end / 5).coerceAtLeast(1)
        val tail = end * 3 / 5
        val intensity = (amplitude.coerceIn(1, 255) * 100 / 255).coerceAtLeast(1)
        return """
            {"Metadata":{"Version":1,"Created":"FuyaoKeyboard","Description":"Key"},
             "Pattern":[{"Event":{"Type":"continuous","RelativeTime":0,"Duration":$end,
             "Parameters":{"Frequency":${frequency.coerceIn(0, 100)},"Intensity":$intensity,
             "Curve":[{"Time":0,"Intensity":0.0,"Frequency":0},
                      {"Time":$peak,"Intensity":1.0,"Frequency":0},
                      {"Time":$tail,"Intensity":0.35,"Frequency":0},
                      {"Time":$end,"Intensity":0.0,"Frequency":0}]}}}]}
        """.trimIndent()
    }
}

internal data class KeyHaptics(
    val pressMs: Int, val pressAmplitude: Int,
    val holdMs: Int, val holdAmplitude: Int,
    val frequency: Int
) {
    fun bounded() = KeyHaptics(pressMs.coerceIn(0, 100), pressAmplitude.coerceIn(0, 255),
        holdMs.coerceIn(0, 100), holdAmplitude.coerceIn(0, 255), frequency.coerceIn(0, 100))

    fun pulse(longPress: Boolean, keyUp: Boolean): KeyPulse {
        val hold = longPress && !keyUp
        val ms = (if (hold) holdMs else pressMs).coerceIn(0, 100)
        val level = (if (hold) holdAmplitude else pressAmplitude).coerceIn(0, 255)
        return KeyPulse(
            if (keyUp && ms > 0) (ms * 2 / 3).coerceAtLeast(1) else ms,
            if (keyUp && level > 0) (level / 2).coerceAtLeast(1) else level,
            frequency.coerceIn(0, 100)
        )
    }

    companion object {
        val Light = KeyHaptics(9, 98, 16, 146, 63)
        val Soft = KeyHaptics(12, 68, 19, 108, 50)
        val Crisp = KeyHaptics(11, 150, 20, 192, 59)
        val Default = KeyHaptics(0, 0, 0, 0, 56)
    }
}

/** Avoid extending an active tap with a release or auto-repeat. Explicit presses
 * and long presses always win. Platform presets have no app-defined duration. */
internal class KeyPulseTiming {
    private var until = 0L
    private var lastFeedback = -100L

    fun suppress(now: Long, event: KeyFeedbackEvent): Boolean = when (event) {
        // Minimum spacing for optional secondary feedback, independent of preset duration.
        KeyFeedbackEvent.Release -> now < until || now - lastFeedback < 40
        KeyFeedbackEvent.Repeat -> now < until || now - lastFeedback < 100
        else -> false
    }

    fun record(now: Long, request: HapticRequest) {
        when (request.route) {
            HapticRoute.Disabled, HapticRoute.SystemDisabled, HapticRoute.Muted, HapticRoute.Unavailable -> return
            else -> lastFeedback = now
        }
        request.pulse?.let { until = now + it.duration }
    }
}
