// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum

enum class HapticEngine(override val stringRes: Int) : ManagedPreferenceEnum {
    Android(R.string.haptic_android),
    HyperOS(R.string.haptic_hyperos)
}

/** Keyboard and preview receipts describe the request only. No key or editor data is retained. */
internal enum class HapticRoute {
    Disabled, SystemDisabled, Platform, Android, RichTap, AndroidFallback, Unavailable
}

internal data class HapticRequest(val route: HapticRoute, val pulse: KeyPulse? = null)

// Some devices expose a keyboard switch independently of the deprecated touch switch.
// A missing setting is not an opt-out. Android still enforces the system vibration policy.
internal fun systemKeyHapticsEnabled(keyboard: Int, touch: Int): Boolean =
    if (keyboard == 0 || keyboard == 1) keyboard == 1 else touch != 0

internal inline fun KeyPulse.dispatch(
    engine: HapticEngine,
    richTap: (KeyPulse) -> Boolean,
    android: (KeyPulse) -> Boolean,
    platform: () -> Boolean
): HapticRequest {
    if (duration > 0) {
        if (engine == HapticEngine.HyperOS) {
            val pulse = copy(duration = duration.coerceAtLeast(4), amplitude = amplitude.takeIf { it > 0 } ?: 128)
            if (richTap(pulse)) return HapticRequest(HapticRoute.RichTap, pulse)
        }
        if (android(this)) {
            val route = if (engine == HapticEngine.HyperOS) HapticRoute.AndroidFallback else HapticRoute.Android
            return HapticRequest(route, this)
        }
    }
    return HapticRequest(if (platform()) HapticRoute.Platform else HapticRoute.Unavailable)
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

    fun overlaps(now: Long, release: Boolean, repeating: Boolean): Boolean =
        (release || repeating) && now < until

    fun record(now: Long, request: HapticRequest) {
        request.pulse?.let { until = now + it.duration }
    }
}
