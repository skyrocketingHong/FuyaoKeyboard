// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.radiusDrawable
import ing.fuyaoskyrocket.keyboard.utils.ContinuousRoundRectDrawable
import ing.fuyaoskyrocket.keyboard.utils.alpha
import kotlin.math.max
import kotlin.math.roundToInt
import splitties.dimensions.dp

internal fun Context.panelLabel(theme: Theme, label: String, size: Float = 14f) = AutoScaleTextView(this).apply {
    applyKeyboardFont()
    setTextColor(theme.keyTextColor)
    setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
    gravity = Gravity.CENTER
    text = label
    scaleMode = AutoScaleTextView.Mode.Proportional
}

internal class PanelSegments(
    context: Context, theme: Theme, labels: List<String>, initial: Int = 0, onSelect: (Int) -> Unit
) : FrameLayout(context) {
    // A fine stroke keeps the thumb readable on a light panel.
    private val thumb = View(context).apply {
        background = ContinuousRoundRectDrawable(
            if (theme.isDark) 0x40ffffff else Color.WHITE, Float.MAX_VALUE,
            strokeWidth = maxOf(1, dp(0.5f).roundToInt()),
            strokeColor = if (theme.isDark) 0x24ffffff else 0x14000000
        )
    }
    private val row = LinearLayout(context)
    private var selected = initial

    init {
        background = radiusDrawable(Float.MAX_VALUE, theme.keyTextColor.alpha(.085f))
        setPadding(dp(2), dp(2), dp(2), dp(2))
        addView(thumb, LayoutParams(1, LayoutParams.MATCH_PARENT, Gravity.LEFT))
        addView(row)
        labels.forEachIndexed { index, label ->
            row.addView(context.panelLabel(theme, label).apply {
                setPadding(dp(3), 0, dp(3), 0)
                mark(index == selected)
                setOnClickListener {
                    if (index != selected) {
                        select(index)
                        onSelect(index)
                    }
                }
            }, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
    }

    // The label ink follows the selection too, so the state does not rest on the thumb alone.
    private fun View.mark(on: Boolean) {
        isSelected = on
        alpha = if (on) 1f else .66f
    }

    fun select(index: Int, animate: Boolean = true) {
        if (selected == index && animate) return
        row.getChildAt(selected).mark(false)
        selected = index
        val child = row.getChildAt(index)
        child.mark(true)
        thumb.animate().cancel()
        val x = child.left.toFloat()
        if (animate && isLaidOut && KeyboardMotion.shouldAnimate()) {
            thumb.animate().translationX(x).setDuration(180).setInterpolator(KeyboardMotion.STANDARD_DECELERATE).start()
        } else thumb.translationX = x
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        thumb.layoutParams.width = ((MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight) /
            row.childCount).coerceAtLeast(1)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed) select(selected, false)
    }
}
