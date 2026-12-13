// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.bar.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Rect
import android.view.View
import android.view.ViewConfiguration
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.ExpandedCandidateStyle
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.window.BaseExpandedCandidateWindow
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.window.FlexboxExpandedCandidateWindow
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.window.GridExpandedCandidateWindow
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.HorizontalCandidateComponent
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import kotlin.math.abs
import kotlin.math.roundToInt

internal class CandidateReveal(
    private val windows: InputWindowManager, private val strip: HorizontalCandidateComponent,
    private val ui: CandidateUi
) {
    private val config = ViewConfiguration.get(ui.ctx)
    private val container get() = windows.view
    private val keyboard get() = windows.getEssentialWindow(KeyboardWindow)
    private var progress = 0f
    private var origin = 0f
    private var anim: ValueAnimator? = null
    private var finish: ((Boolean) -> Unit)? = null
    private var targetOpen = false
    var expanded = false
        private set

    init {
        ui.drag = CandidateDrag(config, this) { ui.expandButton.visibility == View.VISIBLE }
        ui.expandButton.setOnClickListener {
            val open = if (anim != null) !targetOpen else !expanded
            if (begin()) settle(open)
        }
    }

    fun begin(): Boolean {
        stopAnimation()
        origin = progress
        if (finish != null) return true
        if (container.height <= 0) return false
        if (expanded) {
            finish = windows.stageReveal(keyboard, behind = true, ::cancel)
        } else {
            if (!windows.isAttached(keyboard)) return false
            strip.view.stopScroll()
            strip.refreshExpanded()
            if (strip.adapter.itemCount == 0 || ui.expandButton.visibility != View.VISIBLE) return false
            val window: BaseExpandedCandidateWindow<*> = when (AppPrefs.getInstance().keyboard.expandedCandidateStyle.getValue()) {
                ExpandedCandidateStyle.Grid -> GridExpandedCandidateWindow()
                ExpandedCandidateStyle.Flexbox -> FlexboxExpandedCandidateWindow()
            }
            finish = windows.stageReveal(window, behind = false, ::cancel)
            val layout = window.candidateLayout
            layout.drag = CandidateDrag(config, this) { expanded && !layout.recyclerView.canScrollVertically(-1) }
            window.prepareCandidates()
        }
        render(progress)
        return true
    }

    fun move(dy: Float) {
        if (finish != null && KeyboardMotion.shouldAnimate()) render(revealProgress(origin, dy, container.height))
    }

    fun release(velocity: Float, fling: Int) {
        if (finish == null) return
        val open = if (KeyboardMotion.shouldAnimate()) finishExpanded(progress, velocity, fling, expanded) else !expanded
        settle(open, velocity)
    }

    private fun render(value: Float) {
        progress = value
        ui.expandButton.iconRotation = value * 180f
        if (finish == null) return
        // Complementary clips reveal the existing glass exactly once, even mid-drag.
        val cut = (container.height * value).roundToInt()
        container.getChildAt(0).clipBounds = Rect(0, cut, container.width, container.height)
        container.getChildAt(1).clipBounds = Rect(0, 0, container.width, cut)
    }

    fun settle(open: Boolean, velocity: Float = 0f) {
        if (finish == null) return
        stopAnimation()
        targetOpen = open
        val end = if (open) 1f else 0f
        if (!KeyboardMotion.shouldAnimate() || end == progress) {
            complete(open)
            return
        }
        anim = ValueAnimator.ofFloat(progress, end).apply {
            duration = 260L - (abs(velocity) / container.height.coerceAtLeast(1) * 10).toLong().coerceAtMost(40)
            interpolator = KeyboardMotion.EMPHASIZED_DECELERATE
            addUpdateListener { render(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { complete(open) }
            })
        }
        anim?.start()
    }

    private fun stopAnimation() {
        anim?.removeAllListeners()
        anim?.cancel()
        anim = null
    }

    private fun complete(open: Boolean) {
        anim = null
        render(if (open) 1f else 0f)
        val commit = open != expanded
        expanded = open
        val action = finish
        finish = null
        action?.invoke(commit)
    }

    fun cancel() {
        stopAnimation()
        complete(expanded)
    }

    fun detached() {
        cancel()
        expanded = false
        render(0f)
    }
}
