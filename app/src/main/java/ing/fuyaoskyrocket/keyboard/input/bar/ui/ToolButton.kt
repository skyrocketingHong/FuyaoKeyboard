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
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardForeground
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
) : CustomGestureView(context) {

    @DrawableRes private var iconId = icon
    private var toolbar = false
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
        image.imageResource = icon
        setPressHighlightColor(theme.keyPressHighlightColor)
        val size = dp(AppPrefs.getInstance().keyboard.toolbarIconSize.getValue().coerceIn(ToolbarAction.iconSizeRange))
        add(image, lParams(size, size, gravityCenter))
    }

    internal fun alignInToolbar(sizeDp: Int) {
        toolbar = true
        resizeIcon(sizeDp)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (toolbar) centerIcon()
    }

    private fun centerIcon() {
        if (image.width == 0 || image.height == 0) return
        val center = ToolbarIcons.center(context, iconId)
        val mirror = image.drawable.isAutoMirrored && image.layoutDirection == LAYOUT_DIRECTION_RTL
        // Align the rotation pivot itself. Both rotation and icon swaps then
        // leave the visible center at the exact center of the unmodified slot.
        image.pivotX = image.width * if (mirror) 1f - center.x else center.x
        image.pivotY = image.height * center.y
        image.translationX = width / 2f - image.left - image.pivotX
        image.translationY = height / 2f - image.top - image.pivotY
    }

    internal fun useHeaderStyle(microphone: Boolean = false) {
        val style = theme.proStyle ?: return
        background = ProToolbarDrawable(this, theme, style, microphone)
        val ink = when (style) {
            GboardProStyle.Expressive -> theme.accentKeyTextColor
            GboardProStyle.LiquidGlass -> if (microphone || !theme.isDark) 0xff151b36.toInt() else Color.WHITE
            // The sage glass fill has no fixed ink in the theme. Take the one that clears 4.5:1 on it.
            GboardProStyle.Glassmorphism -> keyboardForeground(theme.glassToolbarTint(), theme.keyTextColor)
            else -> theme.keyTextColor
        }
        image.imageTintList = ColorStateList.valueOf(ink)
    }

    internal fun menuState(open: Boolean, empty: Boolean, privateMode: Boolean, animate: Boolean) {
        val pro = theme.proStyle != null
        setIcon(when {
            privateMode -> R.drawable.ic_ms_visibility_off
            pro && open -> R.drawable.ic_ms_arrow_back
            pro || empty -> R.drawable.ic_ms_apps
            else -> R.drawable.ic_ms_expand_more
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
        iconId = icon
        image.imageResource = icon
        if (toolbar) centerIcon()
    }

    fun setPressHighlightColor(@ColorInt color: Int) {
        background = if (!KeyboardMotion.shouldAnimate()) {
            circlePressHighlightDrawable(color)
        } else {
            borderlessRippleDrawable(color, dp(20))
        }
    }
}
