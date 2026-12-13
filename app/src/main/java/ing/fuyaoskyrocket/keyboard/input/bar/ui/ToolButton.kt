/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.bar.ui

import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardSkin

import android.content.Context
import android.content.res.ColorStateList
import android.view.ViewPropertyAnimator
import android.widget.ImageView
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.bar.ToolbarAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView
import ing.fuyaoskyrocket.keyboard.input.keyboardIcon
import ing.fuyaoskyrocket.keyboard.utils.borderlessRippleDrawable
import ing.fuyaoskyrocket.keyboard.utils.circlePressHighlightDrawable
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.gravityCenter
import splitties.views.imageResource

class ToolButton(
    context: Context,
    @DrawableRes icon: Int,
    private val theme: Theme,
    useThemeIcon: Boolean = true,
) : CustomGestureView(context) {

    private val image = imageView {
        isClickable = false
        isFocusable = false
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    var iconRotation: Float
        get() = image.rotation
        set(value) {
            image.rotation = value
        }

    init {
        image.imageTintList = ColorStateList.valueOf(
            if (theme.keyboardSkin == KeyboardSkin.Classic) theme.altKeyTextColor else theme.keyTextColor
        )
        image.imageResource = if (useThemeIcon) theme.keyboardIcon(icon) else icon
        setPressHighlightColor(theme.keyPressHighlightColor)
        val size = dp(AppPrefs.getInstance().keyboard.toolbarIconSize.getValue().coerceIn(ToolbarAction.iconSizeRange))
        add(image, lParams(size, size, gravityCenter))
    }

    internal fun resizeIcon(sizeDp: Int) {
        val size = dp(sizeDp.coerceIn(ToolbarAction.iconSizeRange))
        val params = image.layoutParams
        if (params.width == size) return
        params.width = size
        params.height = size
        image.layoutParams = params
    }

    fun iconAnimate(): ViewPropertyAnimator = image.animate()

    fun setIcon(@DrawableRes icon: Int) {
        image.imageResource = theme.keyboardIcon(icon)
    }

    fun setPressHighlightColor(@ColorInt color: Int) {
        background = if (!KeyboardMotion.shouldAnimate()) {
            circlePressHighlightDrawable(color)
        } else {
            borderlessRippleDrawable(color, dp(20))
        }
    }
}
