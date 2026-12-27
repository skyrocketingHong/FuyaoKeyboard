package ing.fuyaoskyrocket.keyboard.input

import android.animation.ValueAnimator
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs

internal object KeyboardMotion {
    fun shouldAnimate() = !AppPrefs.getInstance().advanced.disableAnimation.getValue() &&
        ValueAnimator.areAnimatorsEnabled()
}
