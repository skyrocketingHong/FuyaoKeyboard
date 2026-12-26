// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import ing.fuyaoskyrocket.keyboard.skins.SkinDesign

val gboardProDesign = SkinDesign(6f, 10, 6, 8, 2, letterWeight = 500, functionWeight = 600)

enum class ProKeyRole { Letter, Function, Space, Action, Language }

/** Units are dp except for the corner fraction, measured against the shorter visible side. */
data class ProShape(
    val side: Float, val top: Float, val bottom: Float, val round: Float, val rim: Float
)

data class ProPaints(val rest: IntArray, val down: IntArray, val rim: IntArray? = null)

/** All gradients are prepared on resize, never during a keypress or a frame draw. */
class ProKeyDrawable(
    private val colors: ProPaints, private val shape: ProShape, private val radius: Float,
    private val density: Float, private val liquid: Boolean, dark: Boolean,
    shadow: Boolean = false, private val showRim: Boolean = true
) : Drawable() {
    private val shadowPaint = if (shadow && colors.rest.first() != Color.TRANSPARENT)
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (dark) 0x38000000 else 0x1e151e2e } else null
    private val shadowAlpha = shadowPaint?.alpha ?: 0
    private val box = RectF()
    private val inner = RectF()
    private val glint = RectF()
    private val facePath = Path()
    private var corner = 0f
    private val normal = Paint(Paint.ANTI_ALIAS_FLAG)
    private val down = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = shape.rim * density
    }
    private val reflection = Paint(Paint.ANTI_ALIAS_FLAG)
    private val highlight = if (dark) 0x16ffffff else 0x74ffffff
    private var pressed = false

    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        val next = android.R.attr.state_pressed in state
        if (pressed == next) return false
        pressed = next
        invalidateSelf()
        return true
    }

    override fun onBoundsChange(bounds: Rect) {
        box.set(bounds)
        if (shadowPaint != null) box.bottom -= density
        if (box.isEmpty) return
        val short = minOf(box.width(), box.height())
        corner = if (shape.round > 0f) short * shape.round else minOf(radius, short / 2)
        facePath.rewind()
        facePath.addRoundRect(box, corner, corner, Path.Direction.CW)
        fun body(paint: Paint, stops: IntArray) {
            if (stops.size == 1) paint.color = stops.first()
            else paint.shader = LinearGradient(0f, box.top, 0f, box.bottom, stops,
                floatArrayOf(0f, if (liquid) .55f else .5f, 1f), Shader.TileMode.CLAMP)
        }
        body(normal, colors.rest)
        body(down, colors.down)
        colors.rim?.let { stops ->
            inner.set(box)
            inner.inset(rim.strokeWidth / 2, rim.strokeWidth / 2)
            rim.shader = LinearGradient(box.left, box.top, if (liquid) box.right else box.left, box.bottom,
                stops, if (stops.size == 5) floatArrayOf(0f, .22f, .5f, .78f, 1f) else null, Shader.TileMode.CLAMP)
            if (liquid) {
                val end = box.bottom - density * 1.5f
                // A key narrower than two insets keeps its rim instead of an inverted glint.
                val pad = minOf(density * 4f, box.width() * .2f)
                if (box.width() > pad * 2) {
                    glint.set(box.left + pad, end - minOf(box.height() * .34f, density * 14f),
                        box.right - pad, end)
                    reflection.shader = LinearGradient(0f, glint.top, 0f, glint.bottom, Color.TRANSPARENT, highlight, Shader.TileMode.CLAMP)
                } else glint.setEmpty()
            }
        }
    }

    override fun draw(canvas: Canvas) {
        if (box.isEmpty) return
        shadowPaint?.let {
            // Only the crescent below the lower edge stays visible. A shadow drawn under the
            // face would show through translucent and glass caps.
            val saved = canvas.save()
            canvas.clipOutPath(facePath)
            canvas.translate(0f, density)
            canvas.drawPath(facePath, it)
            canvas.restoreToCount(saved)
        }
        canvas.drawRoundRect(box, corner, corner, if (pressed) down else normal)
        if (!showRim || colors.rim == null) return
        // The glint lifts the resting cap. Dropping it while pressed deepens the press.
        if (liquid && !glint.isEmpty && !pressed) canvas.drawRoundRect(glint, glint.height() / 2, glint.height() / 2, reflection)
        val r = (corner - rim.strokeWidth / 2).coerceAtLeast(0f)
        canvas.drawRoundRect(inner, r, r, rim)
    }

    override fun setAlpha(alpha: Int) {
        normal.alpha = if (colors.rest.size == 1) Color.alpha(colors.rest[0]) * alpha / 255 else alpha
        down.alpha = if (colors.down.size == 1) Color.alpha(colors.down[0]) * alpha / 255 else alpha
        shadowPaint?.alpha = shadowAlpha * alpha / 255
        rim.alpha = alpha
        reflection.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        normal.colorFilter = colorFilter
        down.colorFilter = colorFilter
        rim.colorFilter = colorFilter
        reflection.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Drawable")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
