// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.hyperos

import android.os.VibrationAttributes
import ing.fuyaoskyrocket.keyboard.utils.appContext

/** Shared on the main thread by the IME and the feedback screen. */
internal object HyperOsHaptics {
    val touch: VibrationAttributes = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)

    private var owners = 0
    private var native = lazy { HyperOsSystemHaptics(appContext.applicationContext) }
    val system get() = native.value
    var richTap = RichTapHaptics()
        private set

    fun acquire(): Boolean = ++owners == 1

    fun release(): Boolean {
        if (--owners != 0) return false
        // HyperOS 4 HapticFeedbackUtil.release() calls Vibrator.cancel(). Our onceOnly
        // instance has no observer to unregister. Drop both caches without stopping the motor.
        native = lazy { HyperOsSystemHaptics(appContext.applicationContext) }
        richTap = RichTapHaptics()
        return true
    }
}
