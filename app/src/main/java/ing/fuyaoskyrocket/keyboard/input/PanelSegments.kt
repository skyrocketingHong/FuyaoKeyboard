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
import ing.fuyaoskyrocket.keyboard.utils.alpha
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
    private val thumb = View(context).apply {
        background = radiusDrawable(Float.MAX_VALUE, if (theme.isDark) 0x40ffffff else Color.WHITE)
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
                isSelected = index == selected
                setOnClickListener {
                    if (index != selected) {
                        select(index)
                        onSelect(index)
                    }
                }
            }, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
    }

    fun select(index: Int, animate: Boolean = true) {
        if (selected == index && animate) return
        row.getChildAt(selected).isSelected = false
        selected = index
        val child = row.getChildAt(index)
        child.isSelected = true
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
