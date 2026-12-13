/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.graphics.*
import android.graphics.drawable.Drawable
import ing.fuyaoskyrocket.keyboard.skins.SkinDesign
import ing.fuyaoskyrocket.keyboard.utils.addContinuousRoundRect

val appleDesign = SkinDesign(9.5f, 11, 6, 6, 4, bottom = 2, shiftInset = 6,
    letterWeight = 420, functionWeight = 500)

data class CapFill(val top: Int, val bottom: Int)

fun appleCap(dark: Boolean, role: GlassRole): CapFill = when {
    role == GlassRole.Action -> if (dark) CapFill(0xff0a84ff.toInt(), 0xff0072e8.toInt())
        else CapFill(0xff007aff.toInt(), 0xff0069e5.toInt())
    role == GlassRole.Letter -> if (dark) CapFill(0x38ffffff, 0x24ffffff)
        else CapFill(0xf2ffffff.toInt(), 0xe0ffffff.toInt())
    dark -> CapFill(0x26ffffff, 0x1affffff)
    else -> CapFill(0xb8dde3ec.toInt(), 0xa3d3dbe6.toInt())
}

/** One cached contour for the face and its two shadow samples. Clip the shadow out of
 * the translucent interior so it never darkens the wallpaper through the cap. */
class GlassKeyCapDrawable(
    private val fill: CapFill, private val radius: Float, dark: Boolean, density: Float, glass: Boolean,
    private val showShadow: Boolean = true, private val showRim: Boolean = true
) : Drawable() {
    private val lip = if (showShadow) density * (if (dark) .75f else .85f) else 0f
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
        if (showShadow) {
            val saved = canvas.save()
            canvas.clipOutPath(face)
            canvas.translate(0f, lip)
            shadow.alpha = shadowAlpha * opacity / 765
            canvas.drawPath(face, shadow)
            canvas.translate(0f, -lip * .48f)
            shadow.alpha = shadowAlpha * opacity * 2 / 765
            canvas.drawPath(face, shadow)
            canvas.restoreToCount(saved)
        }
        canvas.drawPath(face, surface)
        if (showRim) canvas.drawPath(rim, edge)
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
