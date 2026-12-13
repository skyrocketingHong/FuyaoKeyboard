/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardSkin
import ing.fuyaoskyrocket.keyboard.utils.ContinuousRoundRectDrawable
import ing.fuyaoskyrocket.keyboard.utils.addContinuousRoundRect
import ing.fuyaoskyrocket.keyboard.utils.alpha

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

internal enum class GlassRole { Letter, Function, Action, Popup }

/** Alpha is the contribution above the single blurred panel, independent of panel opacity. */
internal fun glassColor(skin: KeyboardSkin, dark: Boolean, role: GlassRole, surface: Int): Int {
    val apple = skin == KeyboardSkin.Apple
    return when (role) {
        GlassRole.Letter -> if (dark) Color.WHITE.alpha(if (apple) .17f else .19f)
            else Color.WHITE.alpha(if (apple) .90f else .83f)
        GlassRole.Function -> when {
            dark -> Color.WHITE.alpha(if (apple) .15f else .11f)
            apple -> Color.WHITE.alpha(.86f)
            else -> 0xffdce2ea.toInt().alpha(.69f)
        }
        GlassRole.Action -> when {
            !apple -> surface.alpha(.92f)
            dark -> Color.WHITE.alpha(.31f)
            else -> 0xffe7ecf3.toInt().alpha(.94f)
        }
        // Popups extend beyond the tinted panel and must carry their own background.
        GlassRole.Popup -> surface.alpha(.94f)
    }
}

internal fun Theme.frostedSurface(surface: Int, role: GlassRole): Int =
    if (ThemeManager.prefs.blurKeyboard.getValue()) glassColor(keyboardSkin, isDark, role, surface) else surface

internal fun Theme.classicKeyBackground(
    @ColorInt color: Int,
    radius: Float,
    edgeWidth: Int,
    hMargin: Int,
    vMargin: Int
): Drawable {
    val prefs = ThemeManager.prefs
    val edge = if (prefs.blurKeyboard.getValue()) classicKeyEdgeColor.alpha(.2f) else classicKeyEdgeColor
    val face = ContinuousRoundRectDrawable(
        color, radius, strokeColor = edge,
        strokeWidth = if (prefs.keyBorderStroke.getValue()) edgeWidth else 0
    )
    if (!prefs.keyShadow.getValue()) return InsetDrawable(face, hMargin, vMargin, hMargin, vMargin)
    val bottom = maxOf(edgeWidth, vMargin)
    val shade = object : InsetDrawable(radiusDrawable(radius, edge), 0) {
        private val outline = android.graphics.Path()

        override fun onBoundsChange(bounds: android.graphics.Rect) {
            super.onBoundsChange(bounds)
            outline.rewind()
            outline.addContinuousRoundRect(bounds.left.toFloat(), bounds.top - edgeWidth.toFloat(),
                bounds.right.toFloat(), bounds.bottom - edgeWidth.toFloat(), radius)
        }

        override fun draw(canvas: Canvas) {
            if (Color.alpha(color) == 255) return super.draw(canvas)
            val saved = canvas.save()
            canvas.clipOutPath(outline)
            super.draw(canvas)
            canvas.restoreToCount(saved)
        }
    }
    return LayerDrawable(arrayOf(shade, face)).apply {
        setLayerInset(0, hMargin, vMargin + edgeWidth, hMargin, bottom - edgeWidth)
        setLayerInset(1, hMargin, vMargin, hMargin, bottom)
    }
}
