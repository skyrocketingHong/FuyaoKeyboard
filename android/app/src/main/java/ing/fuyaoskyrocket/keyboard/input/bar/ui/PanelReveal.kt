// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.bar.ui

import ing.fuyaoskyrocket.ui.motion.InputMotion
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.ExpandedGrid
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.window.ExpandedGridWindow

import android.animation.Animator
import android.graphics.Rect
import android.view.View
import android.view.ViewConfiguration
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import kotlin.math.roundToInt

/** One reversible transition for both candidate and settings grids. The keyboard stays
 * mounted until completion. Cancelling a drag restores the previously committed panel. */
internal class PanelReveal(
    private val windows: InputWindowManager, private val ui: CandidateUi,
    private val onHeaderFade: (Float) -> Unit = {},
    private val create: () -> ExpandedGridWindow<*>?
) {
    private val config = ViewConfiguration.get(ui.ctx)
    private val container get() = windows.view
    private val keyboard get() = windows.getEssentialWindow(KeyboardWindow)
    private var progress = 0f
    private var origin = 0f
    private var anim: Animator? = null
    private var finish: ((Boolean) -> Unit)? = null
    private var targetOpen = false
    val canReverse get() = finish != null && progress > 0f && progress < 1f
    var expanded = false
        private set

    fun drag(eligible: (downX: Float) -> Boolean) = PanelDrag(config, this, eligible)

    fun bind() {
        if (ui.drag != null) return
        ui.drag = drag { ui.expandButton.visibility == View.VISIBLE }
        ui.expandButton.setOnClickListener {
            val open = if (anim != null) !targetOpen else !expanded
            if (begin()) settle(open)
        }
    }

    fun open(animate: Boolean = true) {
        if (expanded || !begin()) return
        if (animate) settle(true) else complete(true)
    }

    fun close(): Boolean {
        if (!expanded && finish == null) return false
        if (begin()) settle(false)
        return true
    }

    fun begin(): Boolean {
        stopAnimation()
        origin = progress
        if (finish != null) return true
        if (windows.bodyHeight <= 0 || windows.revealing) return false
        if (expanded) {
            finish = windows.stageReveal(keyboard, behind = true, ::cancel)
        } else {
            if (!windows.isAttached(keyboard)) return false
            val window = create() ?: return false
            finish = windows.stageReveal(window, behind = false, ::cancel)
            val layout = window.grid
            layout.drag = drag { expanded && layout.atTop }
            ui.showTabs(layout.tabs)
        }
        render(progress)
        return true
    }

    fun move(dy: Float) {
        if (finish != null && KeyboardMotion.shouldAnimate()) render(revealProgress(origin, dy, windows.bodyHeight))
    }

    fun release(velocity: Float, fling: Int) {
        if (finish == null) return
        val open = if (KeyboardMotion.shouldAnimate()) finishExpanded(progress, velocity, fling, expanded) else !expanded
        settle(open, velocity)
    }

    private fun render(value: Float) {
        progress = value
        ui.expandButton.iconRotation = value * 180f
        onHeaderFade(ui.revealTabs(value))
        if (finish == null) return
        // Complementary clips reveal the existing glass exactly once, even mid-drag.
        val panel = container.getChildAt(1) as ExpandedGrid
        panel.reveal(value)
        val extent = maxOf(windows.bodyHeight, container.height - windows.barHeightPx)
        val cut = (extent * value).roundToInt()
        container.getChildAt(0).clipBounds = Rect(0, minOf(cut, windows.bodyHeight), container.width, windows.bodyHeight)
        // The grid starts behind the tabs. The keyboard starts below them.
        panel.clipBounds = Rect(0, 0, container.width, windows.barHeightPx + cut)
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
        anim = InputMotion.candidates(progress, open, velocity, windows.bodyHeight, ::render) { complete(open) }
        anim?.start()
    }

    private fun stopAnimation() {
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
        if (!open) ui.removeTabs()
    }

    fun cancel() {
        if (finish == null) return
        stopAnimation()
        complete(expanded)
    }

    fun detached() {
        cancel()
        expanded = false
        ui.removeTabs()
        render(0f)
    }
}
