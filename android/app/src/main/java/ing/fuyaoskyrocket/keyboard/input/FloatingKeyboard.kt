// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

import android.graphics.Insets
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.updateLayoutParams
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.InputFeedbacks
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardSize
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import kotlin.math.abs
import kotlin.math.roundToInt
import splitties.dimensions.dp

/** The usable interval is in input-view coordinates. A vendor may already have consumed
 * some or all of an inset in the window containing that view. */
internal class FloatingAxis(
    length: Int, offset: Int, window: Int, before: Int, after: Int, margin: Int
) {
    private val start = (before - offset).coerceIn(0, length)
    private val end = (window - after - offset).coerceIn(start, length)
    private val edge = margin.coerceIn(0, (end - start) / 4)
    val available = (end - start - 2 * edge).coerceAtLeast(1)
    private val origin = start + edge

    // Anchor the toolbar, so a preedit row can grow above it without moving the keys.
    fun position(size: Int, fraction: Float, above: Int = 0): Int {
        val travel = (available - size).coerceAtLeast(0)
        return origin + maxOf(above.coerceIn(0, travel), (travel * fraction.coerceIn(0f, 1f)).roundToInt())
    }

    fun fraction(size: Int, position: Float, previous: Float): Float =
        if (available <= size) previous else ((position - origin) / (available - size)).coerceIn(0f, 1f)
}

/** Move the existing IME panel, not the editor, the full-window key preview layer or a new overlay. */
internal class FloatingKeyboard(
    private val input: InputView,
    handle: View,
    private val bubble: View,
    private val integrated: Boolean,
    private val windows: InputWindowManager,
    private val onDrag: () -> Unit
) : View.OnTouchListener {
    private val saved = AppPrefs.getInstance().internal
    private var x = saved.floatingX.getValue().takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: saved.floatingX.defaultValue
    private var y = saved.floatingY.getValue().takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: saved.floatingY.defaultValue
    private val margin = input.dp(8)
    private val slop = ViewConfiguration.get(input.context).scaledTouchSlop
    private val location = IntArray(2)
    private lateinit var horizontal: FloatingAxis
    private lateinit var vertical: FloatingAxis
    private val panel get() = input.keyboardView
    private val bodyHeight get() = panel.height - input.compositionInset
    private var downX = 0f
    private var downY = 0f
    private var originX = 0f
    private var originY = 0f
    private var dragging = false
    private var cancelled = false
    private var savedX = x
    private var savedY = y

    init {
        handle.setOnTouchListener(this)
        fun movement(label: Int, dx: Float, dy: Float) {
            ViewCompat.addAccessibilityAction(handle, handle.context.getString(label)) { _, _ ->
                x = (x + dx).coerceIn(0f, 1f)
                y = (y + dy).coerceIn(0f, 1f)
                save()
                input.requestLayout()
                true
            }
        }
        movement(R.string.floating_left, -.2f, 0f)
        movement(R.string.floating_right, .2f, 0f)
        movement(R.string.floating_up, 0f, -.2f)
        movement(R.string.floating_down, 0f, .2f)
    }

    fun layout(size: KeyboardSize, footer: Int, navigation: Int) {
        val root = input.rootView
        val insets = input.rootWindowInsets?.getInsets(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or
                WindowInsets.Type.mandatorySystemGestures()
        ) ?: Insets.NONE
        input.getLocationInWindow(location)
        horizontal = FloatingAxis(input.width, location[0], root.width, insets.left, insets.right, margin)
        vertical = FloatingAxis(input.height, location[1], root.height, insets.top, maxOf(insets.bottom, navigation), margin)
        val width = minOf(horizontal.available, size.floatingWidthPx)
        if (panel.layoutParams.width != width) panel.updateLayoutParams { this.width = width }
        val preedit = if (bubble.visibility == View.GONE) 0 else bubble.height
        val space = vertical.available - windows.barHeightPx - footer - preedit
        windows.resize(size.heightPx.coerceAtMost(space.coerceAtLeast(1)), footer)
        val dx = horizontal.position(panel.width, x) - panel.left
        val dy = vertical.position(bodyHeight, y, preedit) - input.compositionInset - panel.top
        panel.translationX = dx.toFloat()
        panel.translationY = dy.toFloat()
        if (!integrated && preedit > 0) {
            bubble.translationX = dx.toFloat()
            // Preserve the preedit component's own reveal animation.
            bubble.offsetTopAndBottom(panel.top + dy - bubble.bottom)
        }
    }

    private fun save() {
        saved.floatingX.sharedPreferences.edit {
            putFloat(saved.floatingX.key, x)
            putFloat(saved.floatingY.key, y)
        }
    }

    override fun onTouch(handle: View, event: MotionEvent): Boolean {
        if (cancelled && event.actionMasked != MotionEvent.ACTION_DOWN) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!::horizontal.isInitialized) return false
                cancelled = false
                savedX = x
                savedY = y
                downX = event.rawX
                downY = event.rawY
                originX = panel.x
                originY = panel.y + input.compositionInset
                dragging = false
                handle.isPressed = true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (!dragging && maxOf(abs(dx), abs(dy)) > slop) {
                    dragging = true
                    onDrag()
                    InputFeedbacks.hapticFeedback(handle)
                }
                if (dragging) {
                    x = horizontal.fraction(panel.width, originX + dx, x)
                    y = vertical.fraction(bodyHeight, originY + dy, y)
                    // A traversal also updates the system's IME touch region for this frame.
                    input.requestLayout()
                }
            }
            MotionEvent.ACTION_UP -> {
                handle.isPressed = false
                if (dragging) save() else handle.performClick()
                dragging = false
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                cancelled = true
                handle.isPressed = false
                if (dragging) {
                    x = savedX
                    y = savedY
                    input.requestLayout()
                }
                dragging = false
            }
        }
        return true
    }
}
