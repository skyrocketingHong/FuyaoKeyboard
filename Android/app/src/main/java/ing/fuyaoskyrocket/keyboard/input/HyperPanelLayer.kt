/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.input

import ing.fuyaoskyrocket.keyboard.data.theme.appleGlass

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.graphics.ColorUtils
import androidx.core.view.allViews
import androidx.core.view.ancestors
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.theme.hasKeyBorders
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardSkin
import ing.fuyaoskyrocket.keyboard.input.keyboard.LandscapeLayout
import ing.fuyaoskyrocket.keyboard.input.keyboard.landscapeLayout
import ing.fuyaoskyrocket.keyboard.utils.addContinuousRoundRect
import ing.fuyaoskyrocket.keyboard.utils.continuousRadius
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The transparency switch owns blur and the glass rim. Corner clipping stays independent. */
internal data class PanelEffects(
    val opacity: Float,
    val radiusPx: Int,
    val cornerPx: Float,
    val toolbarInsetPx: Int,
    val floating: Boolean
) {
    val transparent: Boolean get() = radiusPx > 0
}

/** Match the View clip to the arcs submitted to Android's RoundedRectBlurRegion. */
internal fun glassPanelRadii(width: Float, height: Float, requested: Float, allCorners: Boolean = false): FloatArray {
    val r = continuousRadius(width, height, requested)
    return if (allCorners) FloatArray(8) { r } else floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
}

/** Clearance 8 dp below the top, using the same arc as the panel. */
internal fun toolbarCornerInset(radiusDp: Int, transparent: Boolean = false): Int {
    if (radiusDp <= 8) return 0
    if (transparent) return radiusDp - sqrt(16.0 * radiusDp - 64.0).toInt()
    val y = 1.0 - 8.0 / radiusDp
    return ceil(radiusDp * (1.0 - sqrt(sqrt(1.0 - y * y * y * y)))).toInt()
}

internal fun resolvePanelEffects(
    enabled: Boolean,
    opacityPercent: Int,
    blurDp: Int,
    density: Float,
    cornerDp: Int = 0,
    widthDp: Int = Int.MAX_VALUE,
    floating: Boolean = false
): PanelEffects {
    // A narrow window needs room for both 44 dp anchors and at least one toolbar action.
    // Solve (r - x)² + (r - 8)² = r² for the largest fitting circular corner.
    val x = ((widthDp - 3 * 44) / 2).coerceAtLeast(0)
    val limit = if (enabled && x < 96) x + 8 + sqrt(16.0 * x).toInt() else 96
    val corner = if (floating) cornerDp.coerceIn(14, 24) else cornerDp.coerceIn(0, minOf(96, limit))
    return PanelEffects(
        if (enabled) opacityPercent.coerceIn(0, 99) / 100f else 1f,
        if (enabled) (blurDp.coerceIn(1, 160) * density).roundToInt().coerceAtLeast(1) else 0,
        (corner * density).toInt().toFloat(),
        (toolbarCornerInset(corner, enabled) * density).toInt(), floating
    )
}

internal fun Context.panelEffects(): PanelEffects = with(ThemeManager.prefs) {
    resolvePanelEffects(
        blurKeyboard.getValue(), hyperPanelOpacity.getValue(), hyperBlurRadius.getValue(),
        resources.displayMetrics.density, hyperPanelRadius.getValue(), resources.configuration.screenWidthDp,
        floating = landscapeLayout() == LandscapeLayout.Floating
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
    previewBackground: View? = null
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

    val source = background ?: theme.backgroundDrawable(theme.hasKeyBorders)
    val dark = theme.isDark
    val glass = theme.keyboardSkin.panelDefaults
    val base = if (dark) glass.darkBase else glass.lightBase
    val tone = (source as? ColorDrawable)?.color?.or(Color.BLACK) ?: base
    // A flat light panel vanishes on a white page. Trace its top edge with the same arc.
    if (!effects.transparent) {
        val panel = image(source, false)
        if (dark || source !is ColorDrawable) return panel
        return FrameLayout(this).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            descendantFocusability = FrameLayout.FOCUS_BLOCK_DESCENDANTS
            addView(panel)
            addView(TopEdgeOutlineView(context, effects.cornerPx))
        }
    }
    val tint = if (source is ColorDrawable) {
        val stops = if (theme.keyboardSkin == KeyboardSkin.Material ||
            theme.keyboardSkin == KeyboardSkin.Apple && !theme.appleGlass) {
            intArrayOf(ColorUtils.blendARGB(tone, Color.WHITE, .04f), tone, ColorUtils.blendARGB(tone, Color.BLACK, .035f))
        } else if (theme.appleGlass) {
            intArrayOf(ColorUtils.blendARGB(base, Color.WHITE, if (dark) .025f else .28f), base,
                ColorUtils.blendARGB(base, if (dark) Color.BLACK else 0xff526176.toInt(), if (dark) .06f else .025f))
        } else intArrayOf(
            ColorUtils.blendARGB(base, tone, .08f),
            ColorUtils.blendARGB(base, tone, .03f)
        )
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, stops)
    } else source
    return FrameLayout(this).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        descendantFocusability = FrameLayout.FOCUS_BLOCK_DESCENDANTS
        if (previewBackground != null) addView(previewBackground)
        if (effects.opacity > 0f) addView(image(tint, tint is BitmapDrawable).apply { alpha = effects.opacity })
        addView(FrostedGlassOverlayView(context, effects.cornerPx,
            if (dark) glass.darkEdge else glass.lightEdge, dark, tone))
    }
}

/** Paint each upper edge in its own local coordinates. The dock needs no second rim. */
internal abstract class PanelEdgeView(context: Context, private val corner: Float) : View(context) {
    protected val density = resources.displayMetrics.density
    private var regions = emptyList<PanelRegion>()
    var split: SplitPanelShape? = null
        set(value) {
            if (field == value) return
            field = value
            regions = panelRegions(width, height, density, corner, false, value)
            invalidate()
        }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Settings may replace the sampled background after installing the clip.
        split = ancestors.firstNotNullOfOrNull { (it as? View)?.outlineProvider as? PanelOutline }?.split
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        regions = panelRegions(w, h, density, corner, false, split)
    }

    override fun onDraw(canvas: Canvas) {
        for (region in regions) {
            if (!region.rim) continue
            val saved = canvas.save()
            canvas.translate(region.left.toFloat(), region.top.toFloat())
            canvas.clipRect(0f, 0f, region.width, region.height)
            drawEdge(canvas, region.width, region.height, region.radius)
            canvas.restoreToCount(saved)
        }
    }

    protected abstract fun drawEdge(canvas: Canvas, width: Float, height: Float, radius: Float)
}

/** Hairline along the top edge of a light opaque panel, on the same continuous corner the
 * panel is clipped with. The sides and the bottom meet the screen edge and stay bare. */
@SuppressLint("ViewConstructor") // Built only by keyboardPanelLayer with the active corner radius.
private class TopEdgeOutlineView(context: Context, corner: Float) : PanelEdgeView(context, corner) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x14000000
        style = Paint.Style.STROKE
        strokeWidth = context.resources.displayMetrics.density * .75f
    }
    private val path = Path()

    override fun drawEdge(canvas: Canvas, width: Float, height: Float, radius: Float) {
        path.rewind()
        path.addContinuousRoundRect(0f, 0f, width, height, radius, topOnly = true)
        canvas.clipRect(0f, 0f, width, radius + paint.strokeWidth)
        canvas.drawPath(path, paint)
    }
}

private class PanelOutline(
    private val effects: PanelEffects, val split: SplitPanelShape?
) : ViewOutlineProvider() {
    private val path = Path()

    override fun getOutline(view: View, outline: Outline) {
        path.rewind()
        val regions = panelRegions(view.width, view.height, view.resources.displayMetrics.density,
            effects.cornerPx, effects.floating, split)
        for (region in regions) {
            val left = region.left.toFloat()
            val top = region.top.toFloat()
            val right = region.right.toFloat()
            val bottom = region.bottom.toFloat()
            if (effects.transparent) {
                path.addRoundRect(left, top, right, bottom,
                    glassPanelRadii(region.width, region.height, region.radius, region.allCorners), Path.Direction.CW)
            } else {
                path.addContinuousRoundRect(left, top, right, bottom, region.radius, topOnly = !region.allCorners)
            }
        }
        outline.setPath(path)
    }
}

internal fun View.clipKeyboardPanel(effects: PanelEffects, split: SplitPanelShape? = null) {
    clipToOutline = split != null || effects.cornerPx > 0f
    outlineProvider = if (clipToOutline) PanelOutline(effects, split) else ViewOutlineProvider.BACKGROUND
    allViews.filterIsInstance<PanelEdgeView>().firstOrNull()?.split = split
}
