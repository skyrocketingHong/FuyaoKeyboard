/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.input

import android.content.Context
import android.graphics.Outline
import android.graphics.Path
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.theme.hasKeyBorders
import ing.fuyaoskyrocket.keyboard.utils.addContinuousRoundRect
import top.yukonga.miuix.kmp.material.GlassEdgeStrokes
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.material.edgeStroke
import kotlin.math.roundToInt

/** The transparency switch owns blur and the glass rim. Corner clipping stays independent. */
internal data class PanelEffects(val opacity: Float, val radiusPx: Int) {
    val transparent: Boolean get() = radiusPx > 0
}

internal fun resolvePanelEffects(
    enabled: Boolean,
    opacityPercent: Int,
    blurDp: Int,
    density: Float
): PanelEffects = if (enabled) {
    PanelEffects(
        opacityPercent.coerceIn(0, 99) / 100f,
        (blurDp.coerceIn(1, 160) * density).roundToInt().coerceAtLeast(1)
    )
} else PanelEffects(1f, 0)

internal fun Context.panelEffects(): PanelEffects = with(ThemeManager.prefs) {
    resolvePanelEffects(
        blurKeyboard.getValue(), hyperPanelOpacity.getValue(), hyperBlurRadius.getValue(),
        resources.displayMetrics.density
    )
}

/**
 * Live cross-window blur belongs to HyperPanelSurface. Settings can pass a local sample
 * behind the same tint and rim without changing their own window or recording an app.
 */
internal fun Context.keyboardPanelLayer(
    theme: Theme,
    background: Drawable? = null,
    effects: PanelEffects = panelEffects(),
    previewBackground: Drawable? = null
): View {
    fun image(source: Drawable, blur: Boolean) = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setImageDrawable(source)
        if (blur) {
            val radius = effects.radiusPx.toFloat()
            setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
        }
    }

    val layer = if (effects.opacity > 0f) {
        val source = background ?: theme.backgroundDrawable(theme.hasKeyBorders)
        image(source, effects.transparent && source is BitmapDrawable).apply { alpha = effects.opacity }
    } else null
    if (!effects.transparent) return checkNotNull(layer)

    val radius = theme.keyboardPanelRadiusDp.dp
    val rim = GlassShape(topStart = radius, topEnd = radius, bottomEnd = 0.dp, bottomStart = 0.dp)
    val stroke = GlassEdgeStrokes.forTheme(isDark = theme.isDark)
    return FrameLayout(this).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        descendantFocusability = FrameLayout.FOCUS_BLOCK_DESCENDANTS
        if (previewBackground != null) addView(image(previewBackground, blur = true))
        if (layer != null) addView(layer)
        // Keep the glass rim separate so it survives even when the panel tint is fully transparent.
        addView(ComposeView(context).apply {
            isFocusable = false
            isSaveEnabled = false
            setContent {
                Box(Modifier.fillMaxSize().edgeStroke(shape = rim, stroke = stroke))
            }
        })
    }
}

internal val Theme.keyboardPanelRadiusDp: Int
    get() = ThemeManager.prefs.hyperPanelRadius.getValue().coerceIn(0, 96)

internal fun View.roundKeyboardTop(radius: Float) {
    clipToOutline = radius > 0f
    outlineProvider = if (radius <= 0f) ViewOutlineProvider.BACKGROUND else object : ViewOutlineProvider() {
        private val path = Path()

        override fun getOutline(view: View, outline: Outline) {
            path.reset()
            path.addContinuousRoundRect(0f, 0f, view.width.toFloat(), view.height.toFloat(), radius, topOnly = true)
            outline.setPath(path)
        }
    }
}
