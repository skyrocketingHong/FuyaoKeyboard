/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.keyboard

import ing.fuyaoskyrocket.keyboard.data.theme.appleGlass

import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader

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
    if (skin == KeyboardSkin.Apple && role != GlassRole.Popup) return appleCap(dark, role).top
    return when (role) {
        GlassRole.Letter -> Color.WHITE.alpha(if (dark) .19f else .83f)
        GlassRole.Function -> if (dark) Color.WHITE.alpha(.11f) else 0xffdce2ea.toInt().alpha(.69f)
        GlassRole.Action -> surface.alpha(.92f)
        // Popups extend beyond the tinted panel and must carry their own background.
        GlassRole.Popup -> surface.alpha(.94f)
    }
}

internal fun paletteGlassColor(surface: Int, role: GlassRole): Int {
    val cap = when (role) {
        GlassRole.Letter -> 230
        GlassRole.Function -> 214
        GlassRole.Popup -> 240
        GlassRole.Action -> 255
    }
    return ColorUtils.setAlphaComponent(surface, minOf(surface ushr 24, cap))
}

internal fun Theme.frostedSurface(surface: Int, role: GlassRole): Int = when {
    !ThemeManager.prefs.blurKeyboard.getValue() -> surface
    keyboardSkin == KeyboardSkin.Apple && !appleGlass -> paletteGlassColor(surface, role)
    else -> glassColor(keyboardSkin, isDark, role, surface)
}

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

internal data class CapFill(val top: Int, val bottom: Int)

internal fun appleCap(dark: Boolean, role: GlassRole): CapFill = when {
    role == GlassRole.Action -> if (dark) CapFill(0xff0a84ff.toInt(), 0xff0072e8.toInt())
        else CapFill(0xff007aff.toInt(), 0xff0069e5.toInt())
    role == GlassRole.Letter -> if (dark) CapFill(0x38ffffff, 0x24ffffff)
        else CapFill(0xf2ffffff.toInt(), 0xe0ffffff.toInt())
    dark -> CapFill(0x26ffffff, 0x1affffff)
    else -> CapFill(0xb8dde3ec.toInt(), 0xa3d3dbe6.toInt())
}

internal fun tonalCap(color: Int): CapFill {
    val alpha = color ushr 24
    fun shade(tone: Int) = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(color, tone, .025f), alpha)
    return CapFill(shade(Color.WHITE), shade(Color.BLACK))
}

/** One cached contour for the face and its two shadow samples. Clip the shadow out of
 * the translucent interior so it never darkens the wallpaper through the cap. */
internal class GlassKeyCapDrawable(
    private val fill: CapFill, private val radius: Float, dark: Boolean, density: Float, glass: Boolean
) : Drawable() {
    private val lip = density * if (dark) .75f else .85f
    private val face = Path()
    private val rim = Path()
    private val surface = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = maxOf(1f, density * .65f)
    }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (dark) 0x38000000 else 0x1e151e2e
    }
    private val rimColors = when {
        !glass -> intArrayOf(0x24ffffff, 0x06ffffff, 0x0c151e2e)
        dark -> intArrayOf(0x38ffffff, 0x14ffffff, 0x06ffffff)
        else -> intArrayOf(0xe6ffffff.toInt(), 0x33ffffff, 0x1a1e2a3a)
    }
    private val shadowAlpha = shadow.alpha
    private var opacity = 255

    override fun onBoundsChange(bounds: Rect) {
        val l = bounds.left.toFloat()
        val t = bounds.top.toFloat()
        val r = bounds.right.toFloat()
        val b = bounds.bottom - lip
        face.rewind()
        rim.rewind()
        if (b <= t || r <= l) return
        face.addContinuousRoundRect(l, t, r, b, radius)
        val inset = edge.strokeWidth / 2
        rim.addContinuousRoundRect(l + inset, t + inset, r - inset, b - inset, radius - inset)
        surface.shader = LinearGradient(0f, t, 0f, b, fill.top, fill.bottom, Shader.TileMode.CLAMP)
        edge.shader = LinearGradient(0f, t, 0f, b, rimColors, null, Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        val saved = canvas.save()
        canvas.clipOutPath(face)
        canvas.translate(0f, lip)
        shadow.alpha = shadowAlpha * opacity / 765
        canvas.drawPath(face, shadow)
        canvas.translate(0f, -lip * .48f)
        shadow.alpha = shadowAlpha * opacity * 2 / 765
        canvas.drawPath(face, shadow)
        canvas.restoreToCount(saved)
        canvas.drawPath(face, surface)
        canvas.drawPath(rim, edge)
    }

    override fun setAlpha(alpha: Int) {
        opacity = alpha
        surface.alpha = alpha
        edge.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(filter: ColorFilter?) {
        edge.colorFilter = filter
        surface.colorFilter = filter
        shadow.colorFilter = filter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Drawable")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
