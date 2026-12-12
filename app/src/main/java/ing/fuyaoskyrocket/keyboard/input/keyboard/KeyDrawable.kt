/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.utils.ContinuousRoundRectDrawable

fun radiusDrawable(
    r: Float, @ColorInt
    color: Int = Color.WHITE
): Drawable = ContinuousRoundRectDrawable(color, r)

fun insetRadiusDrawable(
    hInset: Int,
    vInset: Int,
    r: Float = 0f,
    @ColorInt color: Int = Color.WHITE
): Drawable = InsetDrawable(
    radiusDrawable(r, color),
    hInset, vInset, hInset, vInset
)

fun insetOvalDrawable(
    hInset: Int,
    vInset: Int,
    @ColorInt color: Int = Color.WHITE
): Drawable = InsetDrawable(
    GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    },
    hInset, vInset, hInset, vInset
)

// Monet and the Gboard palettes omit a shadow token. Derive a darker version of the
// surrounding panel for Classic, preserving an explicit theme color whenever available.
@get:ColorInt
internal val Theme.classicKeyEdgeColor: Int
    get() {
        if (Color.alpha(keyShadowColor) > 0) return keyShadowColor
        val base = if (Color.alpha(backgroundColor) == 0 || backgroundColor == Color.BLACK)
            keyBackgroundColor else backgroundColor
        return ColorUtils.blendARGB(base, Color.BLACK, if (isDark) 0.38f else 0.20f)
    }

internal fun Theme.classicKeyBackground(
    @ColorInt color: Int,
    radius: Float,
    edgeWidth: Int,
    hMargin: Int,
    vMargin: Int
): Drawable {
    val prefs = ThemeManager.prefs
    val edge = classicKeyEdgeColor
    val face = ContinuousRoundRectDrawable(
        color, radius, strokeColor = edge,
        strokeWidth = if (prefs.keyBorderStroke.getValue()) edgeWidth else 0
    )
    if (!prefs.keyShadow.getValue()) return InsetDrawable(face, hMargin, vMargin, hMargin, vMargin)
    val bottom = maxOf(edgeWidth, vMargin)
    return LayerDrawable(arrayOf(radiusDrawable(radius, edge), face)).apply {
        setLayerInset(0, hMargin, vMargin + edgeWidth, hMargin, bottom - edgeWidth)
        setLayerInset(1, hMargin, vMargin, hMargin, bottom)
    }
}
