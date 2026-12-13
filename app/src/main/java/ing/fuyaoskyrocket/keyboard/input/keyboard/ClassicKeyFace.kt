/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef.Appearance.Border
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef.Appearance.Variant
import splitties.dimensions.dp

/** Fcitx5 for Android 0f4ef1d5. Only the visible face is inset, never the input target. */
internal enum class ClassicFace { Flat, Space, Return, Raised, Outlined, Filled }

internal fun classicFace(
    id: Int, border: Border, bordered: Boolean, stroke: Boolean, shadow: Boolean
) = when {
    border == Border.On || (bordered && border != Border.Off) -> when {
        stroke -> ClassicFace.Outlined
        shadow -> ClassicFace.Raised
        else -> ClassicFace.Filled
    }
    id == R.id.button_space -> ClassicFace.Space
    id == R.id.button_return -> ClassicFace.Return
    else -> ClassicFace.Flat
}

internal fun classicRect(color: Int, radius: Float, edge: Int = Color.TRANSPARENT, stroke: Int = 0) =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
        if (stroke > 0) setStroke(stroke, edge)
    }

internal fun View.drawClassicKey(
    face: ClassicFace, theme: Theme, variant: Variant, radius: Float, horizontal: Int, vertical: Int,
    press: Int, ripple: Boolean, widthPx: Int = width, heightPx: Int = height
) {
    val role = if (variant == Variant.Accent) GlassRole.Action else
        if (variant == Variant.Alternative) GlassRole.Function else GlassRole.Letter
    val color = when (variant) {
        Variant.Alternative -> theme.altKeyBackgroundColor
        Variant.Accent -> theme.accentKeyBackgroundColor
        else -> theme.keyBackgroundColor
    }
    val fill = theme.frostedSurface(color, role)
    val edge = theme.keyShadowColor
    fun inset(drawable: Drawable) = InsetDrawable(drawable, horizontal, vertical, horizontal, vertical)
    fun outline(color: Int, stroke: Int) = inset(classicRect(color, radius, edge, dp(stroke)))
    fun shape(color: Int): Drawable = when (face) {
        ClassicFace.Flat -> inset(classicRect(color, 0f))
        ClassicFace.Space -> {
            val x = minOf(dp(10), widthPx / 4)
            val y = ((heightPx - dp(26)) / 2).coerceIn(0, dp(16))
            InsetDrawable(classicRect(color, dp(3f)), x, y, x, y)
        }
        ClassicFace.Return -> {
            val diameter = minOf(widthPx, heightPx, dp(35))
            insetOvalDrawable((widthPx - diameter) / 2, (heightPx - diameter) / 2, color)
        }
        else -> inset(classicRect(color, radius))
    }
    background = when (face) {
        ClassicFace.Flat -> null
        ClassicFace.Space -> shape(theme.frostedSurface(theme.spaceBarColor, GlassRole.Letter))
        ClassicFace.Return -> shape(theme.frostedSurface(theme.accentKeyBackgroundColor, GlassRole.Action))
        ClassicFace.Outlined -> outline(fill, 1)
        ClassicFace.Raised -> LayerDrawable(arrayOf(classicRect(edge, radius), classicRect(fill, radius))).apply {
            setLayerInset(0, horizontal, vertical, horizontal, vertical - dp(1))
            setLayerInset(1, horizontal, vertical, horizontal, vertical)
        }
        ClassicFace.Filled -> shape(fill)
    }
    foreground = if (ripple) RippleDrawable(ColorStateList.valueOf(press), null, shape(Color.WHITE))
    else StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed),
            if (face == ClassicFace.Outlined) outline(Color.TRANSPARENT, 2) else shape(press))
    }
    setPadding(0, 0, 0, 0)
}
