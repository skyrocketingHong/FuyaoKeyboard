/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.bar.ui

import ing.fuyaoskyrocket.keyboard.input.usesGboardControls
import ing.fuyaoskyrocket.keyboard.input.keyboardIcon
import android.content.Context
import android.content.res.ColorStateList
import android.view.ViewPropertyAnimator
import android.widget.ImageView
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView
import ing.fuyaoskyrocket.keyboard.utils.borderlessRippleDrawable
import ing.fuyaoskyrocket.keyboard.utils.circlePressHighlightDrawable
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.wrapContent
import splitties.views.gravityCenter
import splitties.views.imageResource
import splitties.views.padding

class ToolButton(
    context: Context,
    @DrawableRes icon: Int,
    private val theme: Theme,
    private val originalIcon: Boolean = false
) : CustomGestureView(context) {

    companion object {
        val disableAnimation by AppPrefs.getInstance().advanced.disableAnimation
    }

    private val image = imageView {
        isClickable = false
        isFocusable = false
        padding = dp(10)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
    }

    var iconRotation: Float
        get() = image.rotation
        set(value) {
            image.rotation = value
        }

    init {
        image.imageTintList = ColorStateList.valueOf(
            if (theme.usesGboardControls) theme.keyTextColor else theme.altKeyTextColor
        )
        setIcon(icon)
        setPressHighlightColor(theme.keyPressHighlightColor)
        val size = if (theme.usesGboardControls) dp(24) else wrapContent
        if (theme.usesGboardControls) {
            image.padding = 0
            image.scaleType = ImageView.ScaleType.FIT_CENTER
        }
        add(image, lParams(size, size, gravityCenter))
    }

    fun iconAnimate(): ViewPropertyAnimator = image.animate()

    fun setIcon(@DrawableRes icon: Int) {
        image.imageResource = if (originalIcon) icon else theme.keyboardIcon(icon)
    }

    fun setPressHighlightColor(@ColorInt color: Int) {
        background = if (disableAnimation) {
            circlePressHighlightDrawable(color)
        } else {
            borderlessRippleDrawable(color, dp(20))
        }
    }
}
