// SPDX-License-Identifier: MIT
package ing.fuyaoskyrocket.alwave.view

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.os.Build
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import ing.fuyaoskyrocket.alwave.geometry.CapsuleMetrics
import ing.fuyaoskyrocket.alwave.geometry.CapsuleStyle
import ing.fuyaoskyrocket.alwave.physics.CapsuleSpring
import ing.fuyaoskyrocket.alwave.physics.CapsuleSpringFollower

/** Main-thread renderer. Feed normalized targets from a worker-side SpectrumAnalyzer.
 * Does not retain input arrays. Frame callbacks stop when settled, hidden or detached. */
class CapsuleSpectrumView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs), Choreographer.FrameCallback {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var follower = CapsuleSpringFollower()
    private var metrics: CapsuleMetrics? = null
    private var visible = false
    private var pending = false
    private var last = 0L

    /** Size of the expected target array, 6..36. Changing it starts at rest. */
    var bandCount = 6
        set(value) {
            if (field == value) return
            follower = CapsuleSpringFollower(value)
            field = value
            metrics = null
            invalidate()
        }

    /** Logical geometry, independent of screen density. */
    var style = CapsuleStyle()
        set(value) {
            if (field == value) return
            field = value
            metrics = null
            invalidate()
        }

    /** Default ARGB fill. */
    var color = Color.WHITE
        set(value) { field = value; invalidate() }
    /** Optional per-index ARGB fill, evaluated during drawing. */
    var bandColor: ((Int) -> Int)? = null
        set(value) { field = value; invalidate() }
    /** Optional gradient or artwork fill. Takes precedence over colors. */
    var shader: Shader?
        get() = paint.shader
        set(value) { paint.shader = value; invalidate() }

    /** Live motion parameters. Changes preserve velocity. */
    var spring = CapsuleSpring()
    /** Collapse parameters used while paused. */
    var pauseSpring = CapsuleSpring(.60, 1.0)
    /** Snap to each new target when false. */
    var animationEnabled = true
        set(value) { if (field != value) { field = value; wake() } }
    /** Pause collapses to dots. Resume follows the most recently supplied targets. */
    var isPaused = false
        set(value) { if (field != value) { field = value; wake() } }
    /** Optional lightweight frame counter hook. Clear on disposal. */
    var onDrawFrame: (() -> Unit)? = null

    /** Copies normalized amplitudes. Call on the main thread. */
    fun update(targets: FloatArray) {
        follower.update(targets)
        if (!isPaused) wake()
    }

    /** Immediately clear motion and pending frames. */
    fun reset() {
        sleep()
        follower.reset()
        invalidate()
    }

    private fun wake() {
        if (visible && isAttachedToWindow && !pending) {
            pending = true
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun sleep() {
        if (pending) Choreographer.getInstance().removeFrameCallback(this)
        pending = false
        last = 0L
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visible = isVisible
        if (visible) wake() else sleep()
    }

    override fun onDetachedFromWindow() {
        visible = false
        sleep()
        super.onDetachedFromWindow()
    }

    override fun doFrame(frameTimeNanos: Long) {
        pending = false
        if (!visible || !isAttachedToWindow) return
        val dt = if (last == 0L) 1.0 / 60 else (frameTimeNanos - last) * 1e-9
        val animate = animationEnabled && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())
        val moving = follower.step(dt, if (isPaused) pauseSpring else spring, isPaused, animate)
        last = if (moving) frameTimeNanos else 0L
        invalidate()
        if (moving) wake()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        metrics = null
    }

    override fun onDraw(canvas: Canvas) {
        val m = metrics ?: CapsuleMetrics(width, height, bandCount, resources.displayMetrics.density, style)
            .also { metrics = it }
        for (i in 0 until bandCount) {
            val v = follower[i].toFloat().coerceIn(0f, 1f)
            val x = m.first + i * m.stride
            val r = m.barWidth(v) / 2
            val half = m.barHeight(v) / 2
            paint.color = if (shader != null) Color.WHITE else bandColor?.invoke(i) ?: color
            canvas.drawRoundRect(x - r, m.centerY - half, x + r, m.centerY + half, r, r, paint)
        }
        onDrawFrame?.invoke()
    }
}
