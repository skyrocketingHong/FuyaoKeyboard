/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.input

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.theme.hasKeyBorders
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardPanelColor
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardSkin
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge.MaterialLevel
import ing.fuyaoskyrocket.keyboard.hyperos.backgroundBlurRadius
import ing.fuyaoskyrocket.keyboard.utils.alpha
import timber.log.Timber

/** Ignore gaps larger than the actual navigation area, e.g. floating or resized windows. */
internal fun bottomBackdropHeight(bottomInset: Int, gap: Int): Int =
    if (gap in 1..bottomInset) gap else 0

/**
 * Usually the keyboard background extends through the gesture inset itself. Some OEMs
 * instead reserve a strip in the IME decor. In that case paint only the gap, below the
 * system's controls, without any extra inset, overlay window or gesture exclusion.
 */
internal class KeyboardBottomBackdrop(private val input: InputView) {
    private var strip: FrameLayout? = null
    private var level = MaterialLevel.Approximate
    private var requested = 0
    val height: Int get() = strip?.height ?: 0

    private val render = Runnable {
        removeStrip()
        val decor = input.rootView as? FrameLayout ?: return@Runnable
        if (requested <= 0 || !input.isAttachedToWindow || !input.isShown) return@Runnable
        val theme = input.theme
        val layer = FrameLayout(input.context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val params = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, requested, Gravity.BOTTOM)
        // Install at the back so Android keeps drawing and handling its own navigation UI.
        decor.addView(layer, 0, params)
        strip = layer
        if (theme.keyboardSkin != KeyboardSkin.Hyper) {
            layer.setBackgroundColor(theme.keyboardPanelColor(theme.hasKeyBorders))
            return@Runnable
        }
        val prefs = ThemeManager.prefs
        val radius = backgroundBlurRadius(input.resources.displayMetrics.density, prefs.hyperBlurRadius.getValue())
        when (level) {
            MaterialLevel.AospBlur -> runCatching {
                layer.addView(HyperPanelSurface(input.context, radius, 0f) {
                    if (strip === layer && layer.getChildAt(0) is HyperPanelSurface) layer.removeViewAt(0)
                })
            }.onFailure { Timber.d(it, "Could not extend blur under the gesture inset") }
            MaterialLevel.SystemMaterial ->
                HyperOsImeBridge.applySystemMaterial(layer, theme.backgroundColor.alpha(0.12f), radius)
            else -> Unit
        }
        // Use the panel tint, without drawing a second top highlight across the join.
        layer.addView(View(input.context).apply {
            setBackgroundColor(theme.backgroundColor.alpha(prefs.hyperPanelOpacity.getValue().coerceIn(78, 100) / 100f))
        })
    }

    fun update(height: Int) {
        if (!input.isShown) return
        if (requested == height) return
        requested = height
        input.removeCallbacks(render)
        if (height > 0 || strip != null) input.post(render)
    }

    fun setMaterial(value: MaterialLevel) {
        if (value == level) return
        level = value
        if (requested > 0) {
            input.removeCallbacks(render)
            input.post(render)
        }
    }

    fun detach() {
        requested = 0
        input.removeCallbacks(render)
        // InputView can detach while its ancestors are iterating their children.
        val old = strip ?: return
        strip = null
        old.visibility = View.INVISIBLE
        HyperOsImeBridge.clearSystemMaterial(old)
        val parent = old.parent as? FrameLayout ?: return
        input.context.mainExecutor.execute { parent.removeView(old) }
    }

    private fun removeStrip() {
        val old = strip ?: return
        strip = null
        HyperOsImeBridge.clearSystemMaterial(old)
        (old.parent as? FrameLayout)?.removeView(old)
    }
}
