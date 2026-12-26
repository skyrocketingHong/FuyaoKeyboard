package ing.fuyaoskyrocket.keyboard.input

import android.animation.ValueAnimator
import android.view.animation.PathInterpolator
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs

internal object KeyboardMotion {
    val EMPHASIZED_DECELERATE = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
    val STANDARD_DECELERATE = PathInterpolator(0.2f, 0f, 0f, 1f)
    val EMPHASIZED_ACCELERATE = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)

    fun shouldAnimate() = !AppPrefs.getInstance().advanced.disableAnimation.getValue() &&
        ValueAnimator.areAnimatorsEnabled()
}
