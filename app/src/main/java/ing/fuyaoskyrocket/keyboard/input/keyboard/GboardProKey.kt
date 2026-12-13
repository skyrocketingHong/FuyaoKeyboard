// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import androidx.core.graphics.ColorUtils
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.GboardProSpec as Spec
import ing.fuyaoskyrocket.keyboard.data.theme.GboardProStyle
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.utils.alpha

internal enum class ProKeyRole { Letter, Function, Space, Action, Language }

internal fun KeyDef.Appearance.proRole() = when {
    viewId == R.id.button_space || viewId == R.id.button_mini_space -> ProKeyRole.Space
    viewId == R.id.button_lang -> ProKeyRole.Language
    variant == KeyDef.Appearance.Variant.Accent -> ProKeyRole.Action
    this is KeyDef.Appearance.Image || variant != KeyDef.Appearance.Variant.Normal -> ProKeyRole.Function
    else -> ProKeyRole.Letter
}

/** Units are dp except for the corner fraction, measured against the shorter visible side. */
internal data class ProShape(
    val side: Float, val top: Float, val bottom: Float, val round: Float, val rim: Float
)

internal fun proShape(style: GboardProStyle, role: ProKeyRole): ProShape {
    val modifier = role == ProKeyRole.Function || role == ProKeyRole.Action
    return when (style) {
        GboardProStyle.Expressive -> ProShape(2.5f, 0f, 0f, 0f, 0f)
        GboardProStyle.Nothing -> ProShape(Spec.NothingInsetX, Spec.NothingInsetY, Spec.NothingInsetY, Spec.NothingRound, 0f)
        GboardProStyle.LiquidGlass -> ProShape(Spec.LiquidInsetX, Spec.LiquidInsetTop, Spec.LiquidInsetBottom,
            if (role == ProKeyRole.Letter) Spec.LiquidRound else Spec.LiquidFunctionRound, Spec.LiquidStroke)
        GboardProStyle.Glassmorphism -> {
            val kind = when { role == ProKeyRole.Space -> 0; modifier -> 1; else -> 2 }
            ProShape(Spec.GlassX[kind], Spec.GlassTop[kind], Spec.GlassBottom[kind],
                if (kind == 2) Spec.GlassRound else Spec.GlassFunctionRound, Spec.GlassStroke)
        }
    }
}

internal data class ProPaints(val rest: IntArray, val down: IntArray, val rim: IntArray? = null)

private fun solid(color: Int, pressed: Int) = ProPaints(intArrayOf(color), intArrayOf(pressed))

private fun nothing(role: ProKeyRole): ProPaints {
    val colors = when (role) {
        ProKeyRole.Action -> Spec.NothingAction
        ProKeyRole.Space -> Spec.NothingSpace
        ProKeyRole.Letter -> Spec.NothingLetter
        else -> Spec.NothingFunction
    }
    return solid(colors.first(), colors.last())
}

private fun glass(theme: Theme, role: ProKeyRole): ProPaints {
    val dark = theme.isDark
    if (role != ProKeyRole.Action && role != ProKeyRole.Function) return if (dark)
        ProPaints(Spec.GlassDarkLetter, Spec.GlassDarkPressed, Spec.GlassDarkRim)
    else ProPaints(Spec.GlassLightLetter, Spec.GlassLightPressed, Spec.GlassLightRim)
    val sage = if (dark) 0xff2d4927.toInt() else 0xffa2c49c.toInt()
    val ink = ColorUtils.blendARGB(sage, theme.genericActiveBackgroundColor, if (dark) .10f else .14f)
    fun shades(top: Float) = intArrayOf(ink.alpha(top), ink.alpha(top - .08f), ink.alpha(top - .04f))
    val action = role == ProKeyRole.Action
    return if (dark) ProPaints(shades(if (action) .78f else .74f), shades(.88f), Spec.GlassDarkModifierRim)
        else ProPaints(shades(if (action) .70f else .64f), shades(.82f), Spec.GlassLightModifierRim)
}

private fun liquid(theme: Theme, role: ProKeyRole): ProPaints {
    val black = theme.backgroundColor == Color.BLACK
    val function = role != ProKeyRole.Letter
    val base = when {
        black -> if (function) Spec.LiquidBlackFunction else Spec.LiquidBlackLetter
        theme.isDark -> if (function) Spec.LiquidDarkFunction else Spec.LiquidDarkLetter
        else -> if (function) Spec.LiquidLightFunction else Spec.LiquidLightLetter
    }
    val rim = when {
        black -> Spec.LiquidBlackRim
        theme.isDark -> Spec.LiquidDarkRim
        else -> Spec.LiquidLightRim
    }
    val mix = when {
        black -> 0f
        theme.isDark -> if (function) .34f else .22f
        else -> if (function) .25f else .16f
    }
    val surface = if (function) theme.altKeyBackgroundColor else theme.backgroundColor
    val rest = IntArray(3) { ColorUtils.blendARGB(base[it], surface, if (it == 2) mix * .88f else mix) }
    val pressure = floatArrayOf(.22f, .28f, .18f)
    val down = IntArray(3) { ColorUtils.blendARGB(rest[it], theme.genericActiveBackgroundColor, pressure[it]) }
    return ProPaints(rest, down, rim)
}

internal fun proPaints(
    theme: Theme, style: GboardProStyle, role: ProKeyRole, normal: Int, transparent: Boolean
): ProPaints {
    if (normal == Color.TRANSPARENT) return solid(normal, theme.keyPressHighlightColor)
    return when (style) {
        GboardProStyle.Nothing -> nothing(role)
        GboardProStyle.LiquidGlass -> liquid(theme, role)
        GboardProStyle.Glassmorphism -> glass(theme, role)
        GboardProStyle.Expressive -> {
            val base = if (transparent) paletteGlassColor(normal, GlassRole.Letter) else normal
            solid(base, ColorUtils.compositeColors(theme.keyPressHighlightColor, base))
        }
    }
}

/** All gradients are prepared on resize, never during a keypress or a frame draw. */
internal class ProKeyDrawable(
    private val colors: ProPaints, private val shape: ProShape, private val radius: Float,
    private val density: Float, private val liquid: Boolean, dark: Boolean
) : Drawable() {
    private val box = RectF()
    private val inner = RectF()
    private val glint = RectF()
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
        if (box.isEmpty) return
        val short = minOf(box.width(), box.height())
        corner = if (shape.round > 0f) short * shape.round else minOf(radius, short / 2)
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
                glint.set(box.left + density * 4f, end - minOf(box.height() * .34f, density * 14f),
                    box.right - density * 4f, end)
                reflection.shader = LinearGradient(0f, glint.top, 0f, glint.bottom, Color.TRANSPARENT, highlight, Shader.TileMode.CLAMP)
            }
        }
    }

    override fun draw(canvas: Canvas) {
        if (box.isEmpty) return
        canvas.drawRoundRect(box, corner, corner, if (pressed) down else normal)
        if (colors.rim == null) return
        if (liquid && !glint.isEmpty) canvas.drawRoundRect(glint, glint.height() / 2, glint.height() / 2, reflection)
        val r = (corner - rim.strokeWidth / 2).coerceAtLeast(0f)
        canvas.drawRoundRect(inner, r, r, rim)
    }

    override fun setAlpha(alpha: Int) {
        normal.alpha = if (colors.rest.size == 1) Color.alpha(colors.rest[0]) * alpha / 255 else alpha
        down.alpha = if (colors.down.size == 1) Color.alpha(colors.down[0]) * alpha / 255 else alpha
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
