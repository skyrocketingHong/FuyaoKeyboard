// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data

import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum

enum class HapticEngine(override val stringRes: Int) : ManagedPreferenceEnum {
    Android(R.string.haptic_android),
    HyperOS(R.string.haptic_hyperos)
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
