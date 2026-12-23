// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.bar.ui

import android.animation.ValueAnimator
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
import android.view.View
import androidx.core.graphics.ColorUtils
import ing.fuyaoskyrocket.keyboard.data.theme.GboardProSpec as Spec
import ing.fuyaoskyrocket.keyboard.data.theme.GboardProStyle
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.utils.alpha
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

internal fun toolbarWave(angle: Double, pressure: Float, active: Float): Float {
    val depth = Spec.SUNBURST_DEPTH + pressure * (Spec.SUNBURST_PRESSED_DEPTH - Spec.SUNBURST_DEPTH)
    val leaf = Spec.CLOVER_DEPTH + pressure * (Spec.CLOVER_PRESSED_DEPTH - Spec.CLOVER_DEPTH)
    val rays = depth * (1 - cos(angle * Spec.SUNBURST_WAVES))
    val lobes = leaf * (1 + cos(angle * Spec.CLOVER_WAVES))
    return (1 - rays * (1 - active) - lobes * active).toFloat()
}

internal fun toolbarSpring(fraction: Float): Float {
    if (fraction <= 0f || fraction >= 1f) return fraction.coerceIn(0f, 1f)
    val damping = Spec.DEFAULT_SPATIAL_DAMPING.toDouble()
    val phase = 2 * PI * Spec.DEFAULT_SPATIAL_CYCLES
    val frequency = sqrt(1 - damping * damping)
    fun response(t: Double): Double {
        val a = t * phase
        return 1 - exp(-damping * a) * (cos(frequency * a) + damping / frequency * sin(frequency * a))
    }
    return (response(fraction.toDouble()) / response(1.0)).toFloat()
}

/** The sage glass a Glassmorphism toolbar button fills with, tinted toward the theme accent. */
internal fun Theme.glassToolbarTint(): Int {
    val dark = isDark
    val base = if (dark) 0xff2b4625.toInt() else 0xffa2c49c.toInt()
    return ColorUtils.blendARGB(base, genericActiveBackgroundColor, if (dark) .10f else .14f)
}

/** A stateful background, never a transform of the input target or its icon. */
internal class ProToolbarDrawable(
    private val host: View, private val theme: Theme,
    private val style: GboardProStyle, private val mic: Boolean
) : Drawable() {
    private val density = host.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        strokeWidth = density * .8f
    }
    private val path = Path()
    private val square = RectF()
    private var pressed = false
    private var active = false
    private var pressure = 0f
    private var morph = 0f
    private var rotation = 0f
    private var animator: ValueAnimator? = null
    private var opacity = 255

    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        val down = android.R.attr.state_pressed in state
        val expanded = android.R.attr.state_activated in state
        if (down == pressed && expanded == active) return false
        val morphing = expanded != active
        pressed = down
        active = expanded
        if (style != GboardProStyle.Expressive || !host.isShown || !host.isLaidOut || !KeyboardMotion.shouldAnimate()) {
            jumpToCurrentState()
            return true
        }
        animator?.cancel()
        val startPressure = pressure
        val startMorph = morph
        val startRotation = rotation
        val tooth = 360f / Spec.SUNBURST_WAVES
        val turn = when {
            down -> startRotation + .4f * tooth
            expanded -> 0f
            else -> ceil((startRotation + 1f) / tooth) * tooth
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = when {
                morphing -> Spec.DURATION_DEFAULT_SPATIAL_MS
                down -> Spec.DURATION_SUNBURST_PRESS_MS
                else -> Spec.DURATION_FAST_SPATIAL_MS
            }
            interpolator = if (down && !morphing) KeyboardMotion.STANDARD_DECELERATE
                else android.animation.TimeInterpolator(::toolbarSpring)
            addUpdateListener {
                val amount = it.animatedValue as Float
                pressure = startPressure + ((if (down) 1f else 0f) - startPressure) * amount
                morph = startMorph + ((if (expanded) 1f else 0f) - startMorph) * amount
                rotation = startRotation + (turn - startRotation) * amount
                if (amount == 1f && !down) rotation = 0f
                outline()
                invalidateSelf()
            }
            start()
        }
        return true
    }

    override fun jumpToCurrentState() {
        animator?.cancel()
        pressure = if (pressed) 1f else 0f
        morph = if (active) 1f else 0f
        rotation = 0f
        outline()
        invalidateSelf()
    }

    override fun onBoundsChange(bounds: Rect) = outline()

    private fun outline() {
        if (bounds.isEmpty) return
        val width = minOf(bounds.width(), bounds.height()).toFloat()
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        path.rewind()
        paint.shader = null
        edge.shader = null
        when (style) {
            GboardProStyle.Nothing -> {
                val r = (width / 2 - 3 * density).coerceAtLeast(0f)
                square.set(cx - r, cy - r, cx + r, cy + r)
                val corner = minOf(13 * density, r * .68f)
                path.addRoundRect(square, corner, corner, Path.Direction.CW)
                paint.color = Spec.NothingToolbar[if (pressed) 1 else 0]
                edge.color = 0xff323238.toInt()
            }
            GboardProStyle.LiquidGlass -> {
                val r = (width / 2 - 2.4f * density).coerceAtLeast(1f)
                val base = when {
                    mic -> Spec.MicOrb
                    !active -> if (theme.isDark) Spec.MenuOrbDark else Spec.MenuOrbLight
                    theme.backgroundColor == Color.BLACK -> Spec.ActiveOrbBlack
                    theme.isDark -> Spec.ActiveOrbDark
                    else -> Spec.ActiveOrbLight
                }
                val colors = if (!pressed) base else IntArray(3) { index ->
                    ColorUtils.blendARGB(base[index], theme.genericActiveBackgroundColor, if (index == 1) .30f else .25f)
                }
                paint.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r, colors, null, Shader.TileMode.CLAMP)
                edge.color = Color.WHITE.alpha(.55f)
                path.addCircle(cx, cy, r, Path.Direction.CW)
            }
            GboardProStyle.Expressive, GboardProStyle.Glassmorphism -> {
                val frosted = style == GboardProStyle.Glassmorphism
                val radius = if (frosted) {
                    val dark = theme.isDark
                    paint.color = theme.glassToolbarTint().alpha((if (dark) .82f else .72f) + pressure * .1f)
                    edge.shader = LinearGradient(0f, bounds.top.toFloat(), 0f, bounds.bottom.toFloat(),
                        if (dark) Spec.GlassToolbarDark else Spec.GlassToolbarLight, null, Shader.TileMode.CLAMP)
                    width / 2 - 2.6f * density
                } else {
                    paint.color = theme.accentKeyBackgroundColor
                    val diameter = minOf(width * Spec.SUNBURST_SCALE, Spec.STOCK_HEADER_CIRCLE_DP * density)
                    val shrink = if (active) Spec.SUNBURST_ACTIVE_PRESSED_SCALE else Spec.SUNBURST_PRESSED_SCALE
                    diameter * .5f * Spec.HEADER_SUNBURST_ENLARGEMENT * (1f - pressure * (1f - shrink))
                }
                for (index in 0 until Spec.SUNBURST_PATH_STEPS) {
                    val angle = 2 * PI * index / Spec.SUNBURST_PATH_STEPS
                    val wave = if (frosted) 1f + .055f * cos(angle * Spec.SUNBURST_WAVES).toFloat()
                        else toolbarWave(angle, pressure, morph)
                    val x = cx + radius * wave * cos(angle).toFloat()
                    val y = cy + radius * wave * sin(angle).toFloat()
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
            }
        }
    }

    override fun draw(canvas: Canvas) {
        val saved = if (opacity == 255) canvas.save() else canvas.saveLayerAlpha(null, opacity)
        canvas.rotate(rotation, bounds.exactCenterX(), bounds.exactCenterY())
        canvas.drawPath(path, paint)
        if (style != GboardProStyle.Expressive) canvas.drawPath(path, edge)
        if (mic && style == GboardProStyle.Nothing) {
            val body = paint.color
            paint.color = theme.genericActiveBackgroundColor
            canvas.drawCircle(square.right - density * 5.2f, square.top + density * 5.2f, density * 2.8f, paint)
            paint.color = body
        }
        canvas.restoreToCount(saved)
    }

    override fun setAlpha(alpha: Int) { opacity = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) {
        paint.colorFilter = filter
        edge.colorFilter = filter
        invalidateSelf()
    }
    @Deprecated("Deprecated in Drawable")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
