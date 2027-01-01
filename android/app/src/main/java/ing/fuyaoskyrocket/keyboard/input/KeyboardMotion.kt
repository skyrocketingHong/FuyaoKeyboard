package ing.fuyaoskyrocket.keyboard.input

import android.animation.ValueAnimator
import android.content.Context
import ing.fuyaoskyrocket.keyboard.ui.compose.appearanceStore
import ing.fuyaoskyrocket.keyboard.ui.compose.keyboardAppearance
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs

internal object KeyboardMotion {
    fun shouldAnimate() = !AppPrefs.getInstance().advanced.disableAnimation.getValue() &&
        ValueAnimator.areAnimatorsEnabled()

    fun animatePopup(context: Context) = shouldAnimate() && keyboardAppearance(context.appearanceStore()).motion
}
