// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.hyperos

import android.content.Context
import android.os.VibrationAttributes
import ing.fuyaoskyrocket.keyboard.utils.getSystemProperty
import java.lang.reflect.Method

/** Probe once per shared lifetime. Only framework flags belong to HapticFeedbackUtil. */
internal class HyperOsSystemHaptics(context: Context) {
    private val type = runCatching { Class.forName("miui.util.HapticFeedbackUtil") }.getOrNull()
    val linear = runCatching {
        type?.getMethod("isSupportLinearMotorVibrate")?.invoke(null) == true
    }.getOrDefault(false)
    private val instance = if (!linear) null else runCatching {
        // onceOnly avoids a settings observer. The separate always argument stays false.
        type?.getConstructor(Context::class.java, java.lang.Boolean.TYPE)
            ?.newInstance(context, true)
    }.getOrNull()

    val keyboardId = if (instance == null) null else runCatching {
        val constants = Class.forName("miui.view.MiuiHapticFeedbackConstants")
        val id = keyboardFlag(constants)
        check(type!!.getMethod("isSupportedEffect", Integer.TYPE).invoke(instance, id) == true)
        // This overload additionally checks that the motor has a pattern for the flag.
        val configured = try {
            type.getMethod("isSupportLinearMotorVibrate", Integer.TYPE)
        } catch (_: NoSuchMethodException) {
            null
        }
        check(configured?.invoke(null, id) != false)
        id
    }.getOrNull()

    private fun feedback(vararg parameters: Class<*>): Method? = runCatching {
        type?.getMethod("performHapticFeedback", VibrationAttributes::class.java, *parameters)
            ?.takeIf { it.returnType == java.lang.Boolean.TYPE }
    }.getOrNull()

    private val preset = feedback(Integer.TYPE, java.lang.Boolean.TYPE)
        ?: feedback(String::class.java, java.lang.Boolean.TYPE)
    private val presetKey = if (preset?.parameterTypes?.get(1) == String::class.java) "keyboard" else keyboardId
    val hasTouchApi get() = preset != null && instance != null
    val available get() = hasTouchApi && keyboardId != null

    // On HyperOS 4 VibrateUtils ignores suitIntensity when infinite levels are disabled.
    private val custom = if (available && runCatching {
            getSystemProperty("sys.haptic.infinitelevel") in listOf("true", "1")
        }.getOrDefault(false)) {
        feedback(Integer.TYPE, java.lang.Double.TYPE, String::class.java)
    } else null
    val supportsIntensity get() = custom != null

    fun play(percent: Int?): Boolean {
        if (!available) return false
        return runCatching {
            if (percent == null) {
                preset?.invoke(instance, HyperOsHaptics.touch, presetKey, false) == true
            } else {
                // The string is a vendor reason. Usage is always specified by the first argument.
                percent in 1..100 && custom?.invoke(instance, HyperOsHaptics.touch, keyboardId,
                    percent / 100.0, "USAGE_PHYSICAL_EMULATION") == true
            }
        }.getOrDefault(false)
    }

    companion object {
        internal fun keyboardFlag(constants: Class<*>): Int =
            constants.getField("FLAG_MIUI_HAPTIC_KEYBOARD").getInt(null)
    }
}
