// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.animation.Animator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardForeground
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.ui.motion.InputMotion

// The landscape number pad has Backspace on the left.
internal val KeyView.swipeDeleteToRight: Boolean
    get() = left + right < (parent as View).width

/** The row overlay never participates in hit testing or moves the pressed key. */
internal class SwipeDeleteRuler {
    private var track: Track? = null
    private var animator: Animator? = null
    private var showing = false

    fun show(key: KeyView, distance: Float, step: Float) {
        if (track?.key !== key) {
            hide(false)
            track = Track(key, step)
        }
        val view = track ?: return
        view.distance = distance
        if (!showing) reveal(view, true, true)
        view.invalidate()
    }

    fun hide(animate: Boolean) {
        track?.let { reveal(it, false, animate) }
    }

    private fun reveal(view: Track, visible: Boolean, animate: Boolean) {
        animator?.cancel()
        showing = visible
        val target = if (visible) 1f else 0f
        fun finish() {
            animator = null
            if (!visible) {
                view.row.overlay.remove(view)
                track = null
            }
        }
        if (!animate || !KeyboardMotion.shouldAnimate() || view.progress == target) {
            view.progress = target
            finish()
            return
        }
        val start = view.progress
        val distance = view.distance
        animator = InputMotion.preedit(start, visible, false, {
            if (!visible) view.distance = distance * (it / start)
            view.progress = it
            view.invalidate()
        }, ::finish)
        animator?.start()
    }

    private class Track(val key: KeyView, step: Float) : View(key.context) {
        val row = key.parent as ViewGroup
        var distance = 0f
        var progress = 0f
        private val forward = key.swipeDeleteToRight
        private val density = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        private val cap = with(key.face) {
            visibleBounds(Rect(left, top, right, bottom)).apply { offset(key.left, key.top) }
        }
        private val radius = key.face.radius.coerceAtMost(cap.height() / 2f)
        private val theme = key.face.theme
        private val surface = theme.popupBackgroundColor or Color.BLACK
        private val accent = theme.genericActiveBackgroundColor or Color.BLACK
        private val selected = ColorUtils.blendARGB(surface, accent, .24f)
        private val ink = keyboardForeground(surface, theme.popupTextColor)
        private val activeInk = keyboardForeground(selected, accent)
        private val icon = requireNotNull(context.getDrawable(R.drawable.ic_ms_backspace)).mutate()
        private val spacing = if (step >= 28f * density) step / 4 else step

        init {
            val inset = if (forward) cap.left else row.width - cap.right
            layout(inset, cap.top, row.width - inset, cap.bottom)
            icon.setTint(keyboardForeground(accent, theme.genericActiveForegroundColor))
            icon.layoutDirection = key.layoutDirection
            val half = minOf(icon.intrinsicWidth, cap.width(), cap.height()) / 2
            icon.setBounds(-half, -half, half, half)
            row.overlay.add(this)
        }

        override fun onDraw(canvas: Canvas) {
            val height = height.toFloat()
            val half = cap.width() / 2f
            val travel = (width - cap.width()).coerceAtLeast(0).toFloat()
            val offset = distance.coerceIn(0f, travel)
            val span = maxOf(travel * progress, offset)
            val left = if (forward) 0f else width - cap.width() - span
            val right = if (forward) cap.width() + span else width.toFloat()
            val thumb = if (forward) half + offset else width - half - offset
            paint.color = surface
            canvas.drawRoundRect(left, 0f, right, height, radius, radius, paint)
            paint.color = selected
            canvas.drawRoundRect(if (forward) left else thumb, 0f, if (forward) thumb else right,
                height, radius, radius, paint)
            for (index in 0..(span / spacing).toInt()) {
                val delta = index * spacing
                val x = if (forward) half + delta else width - half - delta
                val major = index % 4 == 0
                val tick = height * if (major) .17f else .08f
                paint.color = if (delta < offset) activeInk else ink
                paint.alpha = if (major) 180 else 112
                paint.strokeWidth = density * if (major) 1.5f else 1f
                canvas.drawLine(x, height / 2 - tick, x, height / 2 + tick, paint)
            }
            paint.color = accent
            canvas.drawRoundRect(thumb - half, 0f, thumb + half, height, radius, radius, paint)
            val saved = canvas.save()
            canvas.translate(thumb, height / 2)
            icon.draw(canvas)
            canvas.restoreToCount(saved)
        }
    }
}
