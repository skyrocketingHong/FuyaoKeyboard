// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

import android.content.SharedPreferences
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.AbsListView
import android.widget.ScrollView
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.ui.compose.appearanceStore
import ing.fuyaoskyrocket.keyboard.ui.compose.keyboardAppearance
import ing.fuyaoskyrocket.ui.edgeStrength
import timber.log.Timber

/** Native counterpart of FuyaoScrollEdge. Only filter the view's own rendered pixels.
 * Never register an IME surface as a glass backdrop or capture the editor behind it. */
internal fun ViewGroup.keyboardScrollEdge(titleInsetPx: Int = 0) {
    if (titleInsetPx > 0) {
        setPaddingRelative(paddingStart, paddingTop + titleInsetPx, paddingEnd, paddingBottom)
        clipToPadding = true
    }
    addOnAttachStateChangeListener(KeyboardScrollEdge(this, titleInsetPx))
}

private class KeyboardScrollEdge(private val view: ViewGroup, private val titleInsetPx: Int) : View.OnAttachStateChangeListener,
    ViewTreeObserver.OnPreDrawListener, SharedPreferences.OnSharedPreferenceChangeListener {
    private var store: SharedPreferences? = null
    private var radius = 0f
    private var appliedTop = 0f
    private var appliedBottom = 0f
    private var footer = 0
    private var width = 0
    private var height = 0
    private var shader: RuntimeShader? = null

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
        appliedTop = 0f
        appliedBottom = 0f
        shader = null
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?) {
        val appearance = keyboardAppearance(prefs)
        radius = if (appearance.style.effects && appearance.blur) {
            appearance.edgeRadius * view.resources.displayMetrics.density
        } else 0f
        if (titleInsetPx > 0) view.clipToPadding = radius == 0f
        view.invalidate()
    }

    // Read after layout: a jump, a new adapter or a switch to horizontal mode may emit no dy.
    private fun topDistance(): Float {
        if (!view.canScrollVertically(-1)) return 0f
        return when (view) {
            is RecyclerView -> {
                val layout = view.layoutManager ?: return 0f
                if (!layout.canScrollVertically()) return 0f
                val first = layout.findViewByPosition(0) ?: return Float.MAX_VALUE
                (view.paddingTop - layout.getDecoratedTop(first)).toFloat()
            }
            is AbsListView -> if (view.firstVisiblePosition > 0) Float.MAX_VALUE
                else (view.paddingTop - (view.getChildAt(0)?.top ?: view.paddingTop)).toFloat()
            else -> view.scrollY.toFloat()
        }
    }

    private fun bottomDistance(): Float {
        if (!view.canScrollVertically(1)) return 0f
        val end = view.height - view.paddingBottom
        val last = when (view) {
            is RecyclerView -> {
                val layout = view.layoutManager ?: return 0f
                if (!layout.canScrollVertically()) return 0f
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
        val enabled = radius > 0f && view.width > 0 && view.height > 0
        val top = if (enabled) radius * edgeStrength(topDistance(), 24f * density, 0f) else 0f
        val bottom = if (enabled) radius * edgeStrength(bottomDistance(), 24f * density, 0f) else 0f
        if (appliedTop == top && appliedBottom == bottom && width == view.width &&
            height == view.height && footer == view.paddingBottom) return true
        width = view.width
        height = view.height
        footer = view.paddingBottom
        if (top == 0f && bottom == 0f) {
            view.setRenderEffect(null)
        } else {
            try {
                val filter = shader ?: RuntimeShader(EDGE).also { shader = it }
                filter.setFloatUniform("insets", titleInsetPx.toFloat(), footer.toFloat())
                filter.setFloatUniform("radii", top, bottom)
                filter.setFloatUniform("band", minOf(32f * density, (height - titleInsetPx - footer).coerceAtLeast(1) * .5f))
                filter.setFloatUniform("bounds", width.toFloat(), height.toFloat())
                filter.setFloatUniform("axis", 1f, 0f)
                val horizontal = RenderEffect.createRuntimeShaderEffect(filter, "child")
                filter.setFloatUniform("axis", 0f, 1f)
                val vertical = RenderEffect.createRuntimeShaderEffect(filter, "child")
                view.setRenderEffect(RenderEffect.createChainEffect(vertical, horizontal))
            } catch (error: RuntimeException) {
                Timber.w(error, "Keyboard scroll blur unavailable")
                view.setRenderEffect(null)
                if (titleInsetPx > 0) view.clipToPadding = true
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

    // Separable tent kernel. The radius reaches zero at the lower edge, with no surface tint.
    private companion object {
        const val EDGE = """
            uniform shader child;
            uniform float2 axis;
            uniform float2 insets;
            uniform float2 radii;
            uniform float band;
            uniform float2 bounds;
            half4 main(float2 p) {
                float2 depth = float2(p.y, bounds.y - p.y) - insets;
                bool upper = depth.x < depth.y;
                float distancePx = upper ? depth.x : depth.y;
                float radius = upper ? radii.x : radii.y;
                if (distancePx >= band || radius <= 0.0) return child.eval(p);
                float ramp = smoothstep(0.0, band, distancePx);
                float2 stepPx = axis * (radius * (1.0 - ramp) / 8.0);
                half4 sum = half4(0.0);
                for (int i = -8; i <= 8; ++i) {
                    float2 q = p + stepPx * float(i);
                    sum += child.eval(clamp(q, float2(0.5), bounds - float2(0.5))) * (9.0 - abs(float(i)));
                }
                // Blend into the panel once behind fixed controls, keeping both controls sharp.
                float inset = upper ? insets.x : insets.y;
                float opacity = inset > 0.0 && axis.y > 0.0 ? mix(0.3, 1.0, ramp) : 1.0;
                return sum * (opacity / 81.0);
            }
        """
    }
}
