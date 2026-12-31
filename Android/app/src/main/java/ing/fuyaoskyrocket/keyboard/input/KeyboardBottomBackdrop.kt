/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.input

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge

/** Bound extra vendor controls to the space below a docked keyboard in the IME window. */
internal fun bottomBackdropHeight(bottomInset: Int, gap: Int, vendorLimit: Int = 0): Int =
    if (gap in 1..maxOf(bottomInset, vendorLimit)) gap else 0

internal fun panelBackdropHeight(panelTop: Int, panelHeight: Int, extra: Int, windowHeight: Int): Int {
    val available = (windowHeight - panelTop).coerceAtLeast(0)
    val keyboard = panelHeight.coerceIn(0, available)
    return keyboard + extra.coerceIn(0, available - keyboard)
}

internal class KeyboardBottomBackdrop(
    private val input: InputView,
    val panel: FrameLayout
) {
    private val location = IntArray(2)
    private var requested = 0
    private var pending = false
    private var generation = 0
    private var localParams: ViewGroup.LayoutParams? = null
    var height = 0
        private set

    // A vendor-mounted backdrop can finish its resize one traversal after the keyboard.
    // Both are bottom-aligned. Keep their visible top edges in sync during that frame.
    fun reveal(rowHeight: Int, fraction: Float) {
        val resizeOffset = if (localParams == null) 0 else panel.height - height - input.keyboardView.height
        panel.translationY = resizeOffset + rowHeight * (1f - fraction)
    }

    private val render = Runnable {
        pending = false
        if (!input.isShown || !input.isAttachedToWindow) return@Runnable
        val decor = input.rootView as? FrameLayout ?: return@Runnable
        val keyboard = input.keyboardView
        keyboard.getLocationInWindow(location)
        val left = location[0]
        val top = location[1]
        // A tall landscape keyboard can start above the window. The decor clips its top,
        // but the visible bottom still needs to reach the vendor buttons.
        if (keyboard.width <= 0 || keyboard.height <= 0) return@Runnable
        val total = panelBackdropHeight(top, keyboard.height, requested, decor.height)
        height = (total - keyboard.height).coerceAtLeast(0)
        if (panel.parent !== decor) {
            if (height == 0) return@Runnable
            localParams = panel.layoutParams
            (panel.parent as? ViewGroup)?.removeView(panel)
            // The keyboard clips its children. Only the detached backdrop needs its own clip.
            panel.outlineProvider = keyboard.outlineProvider
            panel.clipToOutline = keyboard.clipToOutline
            decor.addView(panel, 0, FrameLayout.LayoutParams(0, 0, Gravity.LEFT or Gravity.TOP))
        }
        val params = panel.layoutParams as FrameLayout.LayoutParams
        val xOffset = left - decor.paddingLeft
        val yOffset = top - decor.paddingTop
        if (params.width != keyboard.width || params.height != total ||
            params.leftMargin != xOffset || params.topMargin != yOffset) {
            params.width = keyboard.width
            params.height = total
            params.leftMargin = xOffset
            params.topMargin = yOffset
            panel.layoutParams = params
        }
        panel.visibility = View.VISIBLE
        HyperOsImeBridge.recordInputView(keyboard.height, input.navigationInset, height)
    }

    fun show() {
        generation++
        panel.visibility = View.VISIBLE
    }

    fun update(extra: Int) {
        requested = extra
        if (pending || !input.isShown || (extra == 0 && localParams == null)) return
        pending = true
        input.post(render)
    }

    fun detach() {
        input.removeCallbacks(render)
        pending = false
        height = 0
        val params = localParams ?: return
        panel.visibility = View.INVISIBLE
        val ticket = ++generation
        input.context.mainExecutor.execute {
            if (ticket != generation || localParams == null) return@execute
            (panel.parent as? ViewGroup)?.removeView(panel)
            localParams = null
            if (input.isAttachedToWindow) {
                panel.clipToOutline = input.keyboardView.clipToOutline
                (input.keyboardView as ViewGroup).addView(panel, 0, params)
                panel.visibility = View.VISIBLE
            }
        }
    }
}
