/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package org.fcitx.fcitx5.android.input

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RuntimeShader
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewOutlineProvider
import org.fcitx.fcitx5.android.data.theme.KeyboardSkin
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.keyboardSkin
import org.fcitx.fcitx5.android.hyperos.HyperOsImeBridge.MaterialLevel
import org.fcitx.fcitx5.android.utils.alpha
import timber.log.Timber

internal class HyperPanelDrawable(
    private val theme: Theme,
    radius: Float,
    density: Float,
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outlinePath = Path()
    private val radii = topCornerRadii(radius)
    private val panelShader = runCatching { RuntimeShader(PANEL_SHADER) }
        .onFailure { Timber.d(it, "Could not compile the keyboard panel shader") }
        .getOrNull()
        ?.apply {
            setFloatUniform("radius", radius)
            setFloatUniform("edgeWidth", density)
            setColorUniform("edgeLight", Color.WHITE.alpha(if (theme.isDark) 0.18f else 0.6f))
            setColorUniform("edgeShade", theme.keyTextColor.alpha(if (theme.isDark) 0.16f else 0.28f))
        }

    var level: MaterialLevel = MaterialLevel.Approximate
        set(value) {
            if (value == field) return
            field = value
            updateTint()
            invalidateSelf()
        }

    private val tint = theme.backgroundColor.alpha(
        ThemeManager.prefs.hyperPanelOpacity.getValue().coerceIn(78, 100) / 100f
    )
    private var opacity = 255

    init {
        updateTint()
    }

    private fun updateTint() {
        panelShader?.setColorUniform("panelTint", tint)
        panelShader?.setFloatUniform("grainAmount", if (level == MaterialLevel.Approximate) 0.025f else 0f)
    }

    override fun onBoundsChange(bounds: Rect) {
        val width = bounds.width().toFloat()
        val height = bounds.height().toFloat()
        outlinePath.reset()
        outlinePath.addRoundRect(0f, 0f, width, height, radii, Path.Direction.CW)
        panelShader?.setFloatUniform("size", width, height)
    }

    override fun draw(canvas: Canvas) {
        val rect = bounds
        if (rect.isEmpty) return
        val shader = panelShader.takeIf { canvas.isHardwareAccelerated }
        paint.shader = shader
        paint.color = if (shader == null) tint else Color.WHITE
        paint.alpha = Color.alpha(paint.color) * opacity / 255
        canvas.save()
        canvas.translate(rect.left.toFloat(), rect.top.toFloat())
        canvas.drawPath(outlinePath, paint)
        canvas.restore()
    }

    override fun getOutline(outline: Outline) {
        outline.setPath(outlinePath)
        outline.offset(bounds.left, bounds.top)
    }

    override fun setAlpha(alpha: Int) {
        opacity = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Android")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        const val PANEL_SHADER = """
            uniform float2 size;
            uniform float radius;
            uniform float edgeWidth;
            uniform float grainAmount;
            layout(color) uniform half4 panelTint;
            layout(color) uniform half4 edgeLight;
            layout(color) uniform half4 edgeShade;

            half4 main(float2 position) {
                float r = min(radius, min(size.x, size.y) * 0.5);
                float2 q = abs(position - size * 0.5) - (size * 0.5 - r);
                float distance = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
                float rim = smoothstep(-edgeWidth * 1.6, 0.0, distance)
                    * (1.0 - smoothstep(r, r + edgeWidth, position.y));
                float height = clamp(position.y / max(size.y, 1.0), 0.0, 1.0);
                float grain = fract(sin(dot(floor(position), float2(41.17, 73.39))) * 3191.29) - 0.5;
                half4 edge = mix(edgeLight, edgeShade, half(height));
                half3 tint = clamp(panelTint.rgb + half(grain * grainAmount), half(0.0), half(1.0));
                half3 rgb = mix(tint, edge.rgb, half(rim) * edge.a);
                return half4(rgb * panelTint.a, panelTint.a);
            }
        """
    }
}

internal fun topCornerRadii(radius: Float): FloatArray =
    floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)

internal val Theme.keyboardPanelRadiusDp: Int
    get() = with(ThemeManager.prefs) {
        when (keyboardSkin) {
            KeyboardSkin.Hyper -> hyperPanelRadius.getValue().coerceIn(0, 36)
            KeyboardSkin.Classic -> if (classicRoundedPanel.getValue()) 16 else 0
            KeyboardSkin.Material -> if (materialRoundedPanel.getValue()) 16 else 0
        }
    }

internal fun View.roundKeyboardTop(radius: Float) {
    clipToOutline = radius > 0f
    outlineProvider = if (radius <= 0f) ViewOutlineProvider.BACKGROUND else object : ViewOutlineProvider() {
        private val path = Path()
        private val radii = topCornerRadii(radius)

        override fun getOutline(view: View, outline: Outline) {
            path.reset()
            path.addRoundRect(0f, 0f, view.width.toFloat(), view.height.toFloat(), radii, Path.Direction.CW)
            outline.setPath(path)
        }
    }
}
