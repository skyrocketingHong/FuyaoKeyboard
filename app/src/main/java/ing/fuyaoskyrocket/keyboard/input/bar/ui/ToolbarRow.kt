// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.bar.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import ing.fuyaoskyrocket.keyboard.input.bar.ui.idle.ButtonsBarUi
import splitties.dimensions.dp
import kotlin.math.roundToInt

/** Round cumulative boundaries so the last slot always ends at the physical edge. */
internal fun toolbarSlots(width: Int, middleCount: Int, minimum: Int): IntArray {
    val count = middleCount + 2
    if (middleCount == 0 || width < minimum * count) return IntArray(count) { minimum }
    fun edge(i: Int) = (width.toDouble() * i / count).roundToInt()
    return IntArray(count) { edge(it + 1) - edge(it) }
}

internal class ToolbarRow(
    context: Context, private val start: View, body: View, private val end: View,
    private val buttons: ButtonsBarUi
) : LinearLayout(context) {
    init {
        gravity = Gravity.CENTER_VERTICAL
        addView(start, dp(44), LayoutParams.MATCH_PARENT)
        addView(body, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(end, dp(44), LayoutParams.MATCH_PARENT)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val slots = toolbarSlots(width, buttons.visibleCount, dp(44))
        // The animator only swaps the middle content. Both edge slots keep their expanded geometry.
        start.layoutParams.width = slots.first()
        end.layoutParams.width = slots.last()
        buttons.setSlots(slots)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
