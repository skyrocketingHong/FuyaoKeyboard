/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.bar.ui

import android.graphics.Color
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.proStyle
import ing.fuyaoskyrocket.keyboard.data.theme.GboardProStyle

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

    internal fun useHeaderStyle(microphone: Boolean = false) {
        val style = theme.proStyle ?: return
        background = ProToolbarDrawable(this, theme, style, microphone)
        val ink = when (style) {
            GboardProStyle.Expressive -> theme.accentKeyTextColor
            GboardProStyle.LiquidGlass -> if (microphone || !theme.isDark) 0xff151b36.toInt() else Color.WHITE
            else -> theme.keyTextColor
        }
        image.imageTintList = ColorStateList.valueOf(ink)
    }

    internal fun menuState(open: Boolean, empty: Boolean, privateMode: Boolean, animate: Boolean) {
        val pro = theme.proStyle != null
        setIcon(when {
            privateMode -> R.drawable.ic_view_private
            pro && open -> R.drawable.ic_baseline_arrow_back_24
            pro || empty -> R.drawable.gb_key_features
            else -> R.drawable.ic_baseline_expand_more_24
        })
        // Only the Pro drawable has a separate expanded shape. A platform ripple
        // interprets activation as a persistent interaction state.
        isActivated = open && background is ProToolbarDrawable
        if (!animate) background?.jumpToCurrentState()
        val direction = if (resources.configuration.layoutDirection == LAYOUT_DIRECTION_RTL) -1f else 1f
        val angle = when {
            pro || privateMode || empty -> 0f
            open -> 90f * direction
            else -> -90f * direction
        }
        iconAnimate().cancel()
        if (animate && angle != iconRotation && KeyboardMotion.shouldAnimate()) {
            iconAnimate().rotation(angle).setDuration(200L).setInterpolator(KeyboardMotion.EMPHASIZED_DECELERATE).start()
        } else iconRotation = angle
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) background?.jumpToCurrentState()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        background?.jumpToCurrentState()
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

    internal fun tintIcon(color: Int) {
        image.imageTintList = ColorStateList.valueOf(color)
    }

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
