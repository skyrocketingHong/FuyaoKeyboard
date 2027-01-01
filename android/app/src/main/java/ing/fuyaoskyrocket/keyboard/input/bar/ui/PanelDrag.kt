// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.bar.ui

import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import kotlin.math.abs

internal fun claimPanelDrag(dx: Float, dy: Float, slop: Int, expanded: Boolean): Boolean =
    (if (expanded) -dy else dy) > slop && abs(dy) > abs(dx) * 1.25f

internal fun revealProgress(origin: Float, dy: Float, height: Int) =
    (origin + dy / height.coerceAtLeast(1)).coerceIn(0f, 1f)

internal fun finishExpanded(progress: Float, velocity: Float, fling: Int, wasOpen: Boolean): Boolean = when {
    velocity > fling -> true
    velocity < -fling -> false
    wasOpen -> progress > .72f
    else -> progress >= .28f
}

/** Decide the axis once, before RecyclerView can suppress parent interception. */
internal class PanelDrag(
    private val config: ViewConfiguration, private val reveal: PanelReveal,
    private val eligible: (downX: Float) -> Boolean
) {
    private var tracker: VelocityTracker? = null
    private var downX = 0f
    private var x = 0f
    private var y = 0f
    private var captured = false
    private var rejected = false

    fun dispatch(event: MotionEvent, child: (MotionEvent) -> Boolean): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            tracker?.recycle()
            downX = event.x
            x = event.rawX
            y = event.rawY
            captured = false
            rejected = !eligible(downX)
            tracker = if (rejected) null else VelocityTracker.obtain()
        }
        tracker?.addMovement(event)
        val dx = event.rawX - x
        val dy = event.rawY - y
        if (!captured && !rejected && action == MotionEvent.ACTION_MOVE) {
            val slop = config.scaledTouchSlop
            val close = if (reveal.canReverse) dy < 0f else reveal.expanded
            if (claimPanelDrag(dx, dy, slop, close) && eligible(downX) && reveal.begin()) {
                captured = true
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                child(cancel)
                cancel.recycle()
            } else if (maxOf(abs(dx), abs(dy)) > slop) rejected = true
        }
        if (captured && !rejected && action == MotionEvent.ACTION_MOVE) reveal.move(dy)
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
            val velocity = tracker
            tracker = null
            velocity?.computeCurrentVelocity(1000, config.scaledMaximumFlingVelocity.toFloat())
            if (captured && !rejected) {
                if (action == MotionEvent.ACTION_UP) reveal.release(velocity?.yVelocity ?: 0f, config.scaledMinimumFlingVelocity)
                else reveal.settle(reveal.expanded)
            }
            velocity?.recycle()
            rejected = true
        }
        return captured || child(event)
    }
}
