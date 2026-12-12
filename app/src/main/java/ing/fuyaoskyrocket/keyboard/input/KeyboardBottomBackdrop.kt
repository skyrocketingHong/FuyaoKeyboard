/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.input

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import ing.fuyaoskyrocket.keyboard.data.theme.hasKeyBorders
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardPanelColor
import ing.fuyaoskyrocket.keyboard.utils.alpha
import timber.log.Timber

/** Bound extra vendor controls to the space below a docked keyboard in the IME window. */
internal fun bottomBackdropHeight(bottomInset: Int, gap: Int, vendorLimit: Int = 0): Int =
    if (gap in 1..maxOf(bottomInset, vendorLimit)) gap else 0

/**
 * Usually the keyboard background extends through the gesture inset itself. Some OEMs
 * instead reserve a strip in the IME decor. In that case paint only the gap, below the
 * system's controls, without any extra inset, overlay window or gesture exclusion.
 */
internal class KeyboardBottomBackdrop(private val input: InputView, private val effects: PanelEffects) {
    private var strip: FrameLayout? = null
    private var blurred = false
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
        if (blurred) runCatching {
            val surface = HyperPanelSurface(input.context, effects.radiusPx, 0f) {
                if (strip === layer && layer.getChildAt(0) is HyperPanelSurface) layer.removeViewAt(0)
            }
            layer.addView(surface)
        }.onFailure { Timber.d(it, "Could not extend blur under the gesture inset") }
        // No second top highlight or repeated background image across the join.
        layer.addView(View(input.context).apply {
            setBackgroundColor(theme.keyboardPanelColor(theme.hasKeyBorders).alpha(effects.opacity))
        })
    }

    fun update(height: Int) {
        if (!input.isShown) return
        if (requested == height) return
        requested = height
        input.removeCallbacks(render)
        if (height > 0 || strip != null) input.post(render)
    }

    fun setBlur(value: Boolean) {
        if (value == blurred) return
        blurred = value
        if (requested > 0) {
            input.removeCallbacks(render)
            input.post(render)
        }
    }

    fun detach() {
        requested = 0
        blurred = false
        input.removeCallbacks(render)
        // InputView can detach while its ancestors are iterating their children.
        val old = strip ?: return
        strip = null
        old.visibility = View.INVISIBLE
        val parent = old.parent as? FrameLayout ?: return
        input.context.mainExecutor.execute { parent.removeView(old) }
    }

    private fun removeStrip() {
        val old = strip ?: return
        strip = null
        (old.parent as? FrameLayout)?.removeView(old)
    }
}
