// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

import android.content.SharedPreferences
import android.graphics.BlendMode
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.AbsListView
import android.widget.ScrollView
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.ui.LocalAppearance
import ing.fuyaoskyrocket.ui.component.FuyaoScrollEdge
import ing.fuyaoskyrocket.keyboard.ui.compose.appearanceStore
import ing.fuyaoskyrocket.keyboard.ui.compose.keyboardAppearance
import ing.fuyaoskyrocket.ui.edgeStrength
import timber.log.Timber

/** Native counterpart of FuyaoScrollEdge. Only filter the view's own rendered pixels.
 * Never register an IME surface as a glass backdrop or capture the editor behind it. */
internal fun ViewGroup.keyboardScrollEdge(titleInsetPx: Int = 0, fitToRows: Boolean = false) {
    if (titleInsetPx > 0) {
        setPaddingRelative(paddingStart, paddingTop + titleInsetPx, paddingEnd, paddingBottom)
        clipToPadding = true
    }
    addOnAttachStateChangeListener(KeyboardScrollEdge(this, titleInsetPx, fitToRows))
}

/** Keep at least the middle half of a short candidate viewport sharp. */
internal fun rowEdgeBandPx(rowHeight: Int, bodyHeight: Int, density: Float): Float =
    minOf((rowHeight / 2f).coerceIn(16f * density, 28f * density), bodyHeight.coerceAtLeast(0) / 4f)

// Flexbox reports zero scrollbar offset until the whole first line has left.
// Use layout coordinates for both touch arbitration and the two blur ramps.
internal fun RecyclerView.rowScrollDistance(up: Boolean): Int {
    val layout = layoutManager ?: return 0
    if (layout.childCount == 0 || layout.itemCount == 0) return 0
    val edge = layout.findViewByPosition(if (up) 0 else layout.itemCount - 1) ?: return Int.MAX_VALUE
    return if (up) (layout.paddingTop - layout.getDecoratedTop(edge)).coerceAtLeast(0)
        else (layout.getDecoratedBottom(edge) - (height - layout.paddingBottom)).coerceAtLeast(0)
}

private class KeyboardScrollEdge(
    private val view: ViewGroup, titleInsetPx: Int, private val fitToRows: Boolean
) : View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener, SharedPreferences.OnSharedPreferenceChangeListener {
    private var store: SharedPreferences? = null
    private var radius = 0f
    private var appliedTop = 0f
    private var appliedBottom = 0f
    private var appliedBand = 0f
    private var title = titleInsetPx
    private var footer = 0
    private var width = 0
    private var height = 0
    private var filter: KeyboardEdgeFilter? = null

    // Content may pass under a fixed title or footer only while the blur covers it.
    private val fixed get() = title > 0 || footer > 0

    override fun onViewAttachedToWindow(v: View) {
        if (!v.isHardwareAccelerated) return
        val prefs = v.context.appearanceStore()
        store = prefs
        prefs.registerOnSharedPreferenceChangeListener(this)
        onSharedPreferenceChanged(prefs, null)
        v.viewTreeObserver.addOnPreDrawListener(this)
    }

    override fun onViewDetachedFromWindow(v: View) {
        v.viewTreeObserver.removeOnPreDrawListener(this)
        store?.unregisterOnSharedPreferenceChangeListener(this)
        store = null
        if (appliedTop != 0f || appliedBottom != 0f) v.setRenderEffect(null)
        if (fixed && !view.clipToPadding) view.clipToPadding = true
        appliedTop = 0f
        appliedBottom = 0f
        filter = null
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?) {
        val appearance = keyboardAppearance(prefs)
        radius = if (appearance.style.effects && appearance.blur) {
            appearance.edgeRadius * view.resources.displayMetrics.density
        } else 0f
        // Unfiltered content must not show through a transparent title or footer.
        // The next pre-draw lifts the clip again as soon as the blur is applied.
        footer = view.paddingBottom
        if (fixed && !view.clipToPadding) view.clipToPadding = true
        view.invalidate()
    }

    // Read after layout: a jump, a new adapter or a switch to horizontal mode may emit no dy.
    private fun topDistance(): Float {
        if (fitToRows && view is RecyclerView) return view.rowScrollDistance(true).toFloat()
        return when (view) {
            is RecyclerView -> {
                val layout = view.layoutManager ?: return 0f
                if (!layout.canScrollVertically() || layout.childCount == 0) return 0f
                val first = layout.findViewByPosition(0) ?: return Float.MAX_VALUE
                (view.paddingTop - layout.getDecoratedTop(first)).toFloat()
            }
            is AbsListView -> if (view.firstVisiblePosition > 0) Float.MAX_VALUE
                else (view.paddingTop - (view.getChildAt(0)?.top ?: view.paddingTop)).toFloat()
            else -> view.scrollY.toFloat()
        }
    }

    private fun bottomDistance(): Float {
        if (fitToRows && view is RecyclerView) return view.rowScrollDistance(false).toFloat()
        // Scrollbar estimates can omit padded rows. Use the actual visible child bounds.
        val end = view.height - view.paddingBottom
        val last = when (view) {
            is RecyclerView -> {
                val layout = view.layoutManager ?: return 0f
                if (!layout.canScrollVertically() || layout.childCount == 0) return 0f
                if (layout.findViewByPosition(layout.itemCount - 1) == null) return Float.MAX_VALUE
                // The last adapter position need not be the tallest column of a staggered grid.
                var bottom = end
                for (index in 0 until layout.childCount) {
                    val child = layout.getChildAt(index) ?: continue
                    bottom = maxOf(bottom, layout.getDecoratedBottom(child))
                }
                bottom
            }
            is AbsListView -> {
                if (view.lastVisiblePosition < view.count - 1) return Float.MAX_VALUE
                view.getChildAt(view.childCount - 1)?.bottom ?: end
            }
            is ScrollView -> (view.getChildAt(0)?.bottom ?: end) - view.scrollY
            else -> end
        }
        return (last - end).coerceAtLeast(0).toFloat()
    }

    override fun onPreDraw(): Boolean {
        if (!view.isShown) return true
        val density = view.resources.displayMetrics.density
        val titleInsetPx = if (fitToRows) view.paddingTop else title
        val padding = view.paddingBottom
        // Rows have a uniform height within each filter, including emoji and preview drafts.
        val band = if (fitToRows) {
            rowEdgeBandPx(view.getChildAt(view.childCount / 2)?.height ?: 0, view.height - titleInsetPx - padding, density)
        } else 24f * density
        val enabled = radius > 0f && view.width > 0 && view.height > 0 && band > 0f
        val top = if (enabled) radius * edgeStrength(topDistance(), 24f * density, 0f) else 0f
        val bottom = if (enabled) radius * edgeStrength(bottomDistance(), 24f * density, 0f) else 0f
        // Unfiltered content must not show through a transparent title or footer.
        val clip = top == 0f && bottom == 0f
        val fixed = titleInsetPx > 0 || padding > 0
        if (appliedTop == top && appliedBottom == bottom && width == view.width && height == view.height &&
            title == titleInsetPx && footer == padding && appliedBand == band && (!fixed || view.clipToPadding == clip)) return true
        width = view.width
        height = view.height
        title = titleInsetPx
        footer = padding
        appliedBand = band
        // RecyclerView requests a new layout even if assigned its current value.
        // The edge strength can change on every frame of a reverse fling.
        if (fixed && view.clipToPadding != clip) view.clipToPadding = clip
        if (top == 0f && bottom == 0f) {
            view.setRenderEffect(null)
        } else {
            try {
                val effect = filter ?: KeyboardEdgeFilter(fadeWithScroll = fitToRows, candidates = fitToRows).also { filter = it }
                view.setRenderEffect(effect.create(width, height, titleInsetPx, footer, radius, top, bottom, band))
            } catch (error: RuntimeException) {
                Timber.w(error, "Keyboard scroll blur unavailable")
                view.setRenderEffect(null)
                if (fixed && !view.clipToPadding) view.clipToPadding = true
                radius = 0f
                appliedTop = 0f
                appliedBottom = 0f
                return true
            }
        }
        appliedTop = top
        appliedBottom = bottom
        return true
    }
}

// Keep FuyaoUI's overscroll and haptics once per viewport. The IME owns the shorter blur band.
@Composable
internal fun Modifier.keyboardScrollEdge(state: ScrollState, titlePx: Int = 0, footerPx: Int = 0): Modifier =
    keyboardEdges(titlePx, footerPx, { state.value.toFloat() }, {
        if (footerPx > 0) (state.maxValue - state.value).coerceAtLeast(0).toFloat() else 0f
    })
        .FuyaoScrollEdge(0.dp, state, safe = false)

@Composable
internal fun Modifier.keyboardScrollEdge(state: LazyListState, titlePx: Int, footerPx: Int): Modifier =
    keyboardEdges(titlePx, footerPx, {
        if (state.firstVisibleItemIndex > 0) Float.MAX_VALUE else state.firstVisibleItemScrollOffset.toFloat()
    }, {
        val layout = state.layoutInfo
        val last = layout.visibleItemsInfo.lastOrNull()
        when {
            !state.canScrollForward || last == null -> 0f
            last.index < layout.totalItemsCount - 1 -> Float.MAX_VALUE
            else -> (last.offset + last.size + layout.afterContentPadding - layout.viewportEndOffset)
                .coerceAtLeast(0).toFloat()
        }
    }).FuyaoScrollEdge(0.dp, state, safe = false)

// Private pages retain FuyaoUI's viewport, clipping and feedback. Only filter
// their own RenderNode, with no backdrop registration or recorded graphics layer.
@Composable
internal fun Modifier.privatePageEdge(height: Dp, distance: () -> Float): Modifier =
    keyboardEdges(with(LocalDensity.current) { height.roundToPx() }, 0, distance, { 0f }, privatePage = true)

// A zero height keeps FuyaoScrollEdge's scrollEndHaptic and Miuix rebound without
// protectChrome, which would cut every blurred pixel above the title.
@Composable
internal fun Modifier.privatePageEdge(height: Dp, state: ScrollState): Modifier =
    privatePageEdge(height) { state.value.toFloat() }.FuyaoScrollEdge(0.dp, state, safe = false)

@Composable
internal fun Modifier.privatePageEdge(height: Dp, state: LazyListState): Modifier =
    privatePageEdge(height) {
        if (state.firstVisibleItemIndex > 0) Float.MAX_VALUE else state.firstVisibleItemScrollOffset.toFloat()
    }.FuyaoScrollEdge(0.dp, state, safe = false)

@Composable
private fun Modifier.keyboardEdges(
    titlePx: Int, footerPx: Int, topDistance: () -> Float, bottomDistance: () -> Float, privatePage: Boolean = false
): Modifier {
    val appearance = LocalAppearance.current
    val enabled = appearance.style.effects && appearance.blur && LocalView.current.isHardwareAccelerated
    val failed = remember(enabled) { mutableStateOf(false) }
    if (!enabled || failed.value) return if (titlePx == 0 && footerPx == 0) this else drawWithContent {
        clipRect(top = titlePx.toFloat(), bottom = size.height - footerPx) { this@drawWithContent.drawContent() }
    }
    // Center the private page's transition on the header edge. With effects off,
    // clipping above still uses the full measured height of the title and tabs.
    val bandDp = if (privatePage) 32f else 24f
    val startPx = if (privatePage) (titlePx - with(LocalDensity.current) { 16.dp.roundToPx() }).coerceAtLeast(0) else titlePx
    val filter = remember(privatePage) {
        lazy(LazyThreadSafetyMode.NONE) { KeyboardEdgeFilter(fadeWithScroll = privatePage) }
    }
    val density = LocalDensity.current.density
    val radius = appearance.edgeRadius * density
    // Once the scroll passes the activation distance the effect stays unchanged.
    val top = remember(topDistance, radius, density) {
        derivedStateOf { radius * edgeStrength(topDistance(), 24f * density, 0f) }
    }
    val bottom = remember(bottomDistance, radius, density) {
        derivedStateOf { radius * edgeStrength(bottomDistance(), 24f * density, 0f) }
    }
    return graphicsLayer {
        renderEffect = if (size.isEmpty() || (top.value == 0f && bottom.value == 0f)) null else try {
            filter.value.compose(size.width.toInt(), size.height.toInt(), startPx, footerPx,
                density, radius, top.value, bottom.value, bandDp)
        } catch (error: RuntimeException) {
            Timber.w(error, "Keyboard scroll blur unavailable")
            failed.value = true
            null
        }
    }
}

/** Three hardware Gaussian levels cross-faded with the sharp input, in the manner of
 * FuyaoUI's progressive blur. A weaker edge leans on the lighter levels instead of a
 * smaller kernel, so the pyramid is built once per radius. Unchanged parameters return
 * the same effect, so a settled viewport keeps its layer untouched. */
private class KeyboardEdgeFilter(fadeWithScroll: Boolean = false, candidates: Boolean = false) {
    private data class Key(val width: Int, val height: Int, val title: Int, val footer: Int, val radius: Float,
                           val top: Float, val bottom: Float, val band: Float)

    private val shader = RuntimeShader(EDGE).apply {
        setFloatUniform("candidates", if (candidates) 1f else 0f)
        setFloatUniform("fadeWithScroll", if (fadeWithScroll) 1f else 0f)
    }
    private var layers: List<RenderEffect> = emptyList()
    private var key: Key? = null
    private var cached: RenderEffect? = null
    private var wrapped: androidx.compose.ui.graphics.RenderEffect? = null

    fun create(width: Int, height: Int, title: Int, footer: Int, maxRadius: Float,
               top: Float, bottom: Float, bandPx: Float): RenderEffect {
        val band = minOf(bandPx, (height - title - footer) * .5f).coerceAtLeast(1f)
        val next = Key(width, height, title, footer, maxRadius, top, bottom, band)
        key?.let { if (it == next) return checkNotNull(cached) }
        if (key?.radius != next.radius) {
            layers = LEVELS.map { RenderEffect.createBlurEffect(maxRadius * it, maxRadius * it, Shader.TileMode.CLAMP) }
        }
        key = next
        shader.setFloatUniform("insets", title.toFloat(), footer.toFloat())
        shader.setFloatUniform("strength", (top / maxRadius).coerceIn(0f, 1f), (bottom / maxRadius).coerceIn(0f, 1f))
        shader.setFloatUniform("band", band)
        shader.setFloatUniform("bounds", width.toFloat(), height.toFloat())

        fun mask(level: Int): RenderEffect {
            shader.setFloatUniform("level", level.toFloat())
            return RenderEffect.createRuntimeShaderEffect(shader, "child")
        }

        // Mix premultiplied pixels. Drawing the sharp input under a blurred glyph
        // would leave a sharp copy visible through it.
        var stack: RenderEffect = mask(4)
        for (i in layers.indices.reversed()) {
            stack = RenderEffect.createBlendModeEffect(stack,
                RenderEffect.createChainEffect(mask(i + 1), layers[i]), BlendMode.PLUS)
        }
        cached = stack
        wrapped = null
        return stack
    }

    /** Wrap the platform effect once per change and hand Compose the same instance otherwise. */
    fun compose(width: Int, height: Int, title: Int, footer: Int, density: Float, maxRadius: Float,
                top: Float, bottom: Float, bandDp: Float): androidx.compose.ui.graphics.RenderEffect {
        val effect = create(width, height, title, footer, maxRadius, top, bottom, bandDp * density)
        return wrapped ?: effect.asComposeRenderEffect().also { wrapped = it }
    }

    // The former 17-tap tent kernel ghosted glyphs on dense screens and at large radii.
    // The four weights sum to one at every pixel, so brightness never changes.
    private companion object {
        const val CURVE = 2.1f
        val LEVELS = floatArrayOf(1f, 0.45f, 0.16f)
        const val EDGE = """
            uniform shader child;
            uniform float level;
            uniform float2 insets;
            uniform float2 strength;
            uniform float fadeWithScroll;
            uniform float candidates;
            uniform float band;
            uniform float2 bounds;
            half4 main(float2 p) {
                // Depth into the scrolling body below the title and above the footer.
                float2 depth = float2(p.y, bounds.y - p.y) - insets;
                bool upper = depth.x < depth.y;
                float s = upper ? strength.x : strength.y;
                float distancePx = upper ? depth.x : depth.y;
                // PLUS adds all four passes. Only the sharp pass may contribute outside the blur.
                // clipToPadding is shared by the two ends. Never reveal sharp text at
                // the inactive end or while the first few pixels pass under controls.
                if (distancePx <= 0.0 && (candidates > 0.0 || (!upper && insets.y > 0.0))) {
                    float cover = 0.34 * s * (1.0 - 0.5 * smoothstep(0.0, band, -distancePx));
                    return level == 1.0 ? child.eval(p) * half(cover) : half4(0.0);
                }
                if (s <= 0.0 || distancePx >= band) {
                    return level == 4.0 ? child.eval(p) : half4(0.0);
                }
                // Strongest inside a fixed area, fading to nothing within the band.
                float ramp = pow(smoothstep(0.0, 1.0, clamp(distancePx / band, 0.0, 1.0)), $CURVE);
                // A weaker edge leans on the lighter levels instead of a smaller kernel.
                float edge = 1.0 - s * (1.0 - ramp);
                // Grow the transition out from the fixed edge. Its first pixel
                // already uses the fully blurred sample even on a very slow drag.
                if (candidates > 0.0) {
                    edge = pow(smoothstep(0.0, max(1.0, band * s), distancePx), $CURVE);
                }
                float weight = smoothstep(0.0, 1.0, level - 3.0 * edge)
                             - smoothstep(0.0, 1.0, level - 1.0 - 3.0 * edge);
                // Blend into the panel once behind fixed controls, keeping both controls sharp.
                float inset = upper ? insets.x : insets.y;
                // Candidate and private page opacity follow the blur from the first scrolled pixel.
                float fade = mix(ramp, edge, fadeWithScroll);
                float opacity = inset > 0.0 ? mix(0.62, 1.0, fade) : 1.0;
                if (candidates > 0.0) opacity = mix(0.34 * s, 1.0, edge);
                return child.eval(p) * half(weight * opacity);
            }
        """
    }
}
