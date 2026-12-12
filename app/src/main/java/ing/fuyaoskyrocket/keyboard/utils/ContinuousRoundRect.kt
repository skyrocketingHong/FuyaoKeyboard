/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.utils

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import kotlin.math.sqrt

// x⁴ + y⁴ = 1 meets a straight edge with zero curvature and zero curvature derivative
// (G3). Android paths only support up to cubics. Cache a Hermite approximation of one
// quadrant with the analytic tangents, then rotate it for every key and clipping mask.
private const val HALF_SEGMENTS = 4
private data class Sample(val x: Float, val y: Float, val dx: Float, val dy: Float)

private val quadrant = Array(HALF_SEGMENTS * 2 + 1) { index ->
    val t = minOf(index, HALF_SEGMENTS * 2 - index).toFloat() / HALF_SEGMENTS
    val denominator = 1f + t * t * t * t
    val y = 1f / sqrt(sqrt(denominator))
    val x = t * y
    val dx = y / (denominator * 3f * HALF_SEGMENTS)
    val dy = -t * t * t * dx
    if (index <= HALF_SEGMENTS) Sample(x, y, dx, dy) else Sample(y, x, -dy, -dx)
}

internal fun Path.addCorner(cx: Float, cy: Float, startX: Float, startY: Float) {
    for (i in 1 until quadrant.size) {
        val a = quadrant[i - 1]
        val b = quadrant[i]
        // Keep the endpoint control polygon strictly inside the tangent lines.
        val ax = (a.x + a.dx).coerceAtMost(1f)
        val ay = a.y + a.dy
        val bx = b.x - b.dx
        val by = (b.y - b.dy).coerceAtMost(1f)
        cubicTo(
            cx + startX * ay - startY * ax, cy + startY * ay + startX * ax,
            cx + startX * by - startY * bx, cy + startY * by + startX * bx,
            cx + startX * b.y - startY * b.x, cy + startY * b.y + startX * b.x,
        )
    }
}

internal fun continuousRadius(width: Float, height: Float, radius: Float): Float =
    minOf(width * .5f, height * .5f, radius).coerceAtLeast(0f)

/** Appends a clockwise closed path. The keyboard panel stays square along its bottom edge. */
fun Path.addContinuousRoundRect(
    left: Float, top: Float, right: Float, bottom: Float, radius: Float, topOnly: Boolean = false,
) {
    if (right <= left || bottom <= top) return
    val r = continuousRadius(right - left, bottom - top, radius)
    val lower = if (topOnly) 0f else r
    addContinuousRoundRect(left, top, right, bottom, r, r, lower, lower)
}

/** Independent radii are in physical clockwise order. Callers resolve RTL before drawing. */
internal fun Path.addContinuousRoundRect(
    left: Float, top: Float, right: Float, bottom: Float,
    topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
) {
    if (right <= left || bottom <= top) return
    if (topLeft == 0f && topRight == 0f && bottomRight == 0f && bottomLeft == 0f) {
        addRect(left, top, right, bottom, Path.Direction.CW)
        return
    }
    moveTo(left + topLeft, top)
    lineTo(right - topRight, top)
    if (topRight > 0f) addCorner(right - topRight, top + topRight, 0f, -topRight)
    lineTo(right, bottom - bottomRight)
    if (bottomRight > 0f) addCorner(right - bottomRight, bottom - bottomRight, bottomRight, 0f)
    lineTo(left + bottomLeft, bottom)
    if (bottomLeft > 0f) addCorner(left + bottomLeft, bottom - bottomLeft, 0f, bottomLeft)
    lineTo(left, top + topLeft)
    if (topLeft > 0f) addCorner(left + topLeft, top + topLeft, -topLeft, 0f)
    close()
}

class ContinuousRoundRectDrawable(
    color: Int,
    radius: Float,
    private val topOnly: Boolean = false,
    private val strokeWidth: Int = 0,
    private val strokeColor: Int = Color.TRANSPARENT,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var opacity = 255

    var radius = radius
        set(value) {
            if (value == field) return
            field = value
            onBoundsChange(bounds)
            invalidateSelf()
        }
    var color = color
        set(value) {
            if (value == field) return
            field = value
            invalidateSelf()
        }

    override fun onBoundsChange(bounds: Rect) {
        path.rewind()
        path.addContinuousRoundRect(
            bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(),
            bounds.bottom.toFloat(), radius, topOnly
        )
    }

    override fun getOutline(outline: Outline) {
        outline.setPath(path)
        outline.alpha = (Color.alpha(color) * opacity) / (255f * 255f)
    }

    override fun draw(canvas: Canvas) {
        paint.color = color
        paint.alpha = Color.alpha(color) * opacity / 255
        canvas.drawPath(path, paint)
        if (strokeWidth > 0) {
            val saved = canvas.save()
            canvas.clipPath(path)
            paint.color = strokeColor
            paint.alpha = Color.alpha(strokeColor) * opacity / 255
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * strokeWidth
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.FILL
            canvas.restoreToCount(saved)
        }
    }

    override fun getAlpha() = opacity

    override fun setAlpha(alpha: Int) {
        if (alpha == opacity) return
        opacity = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Android")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
