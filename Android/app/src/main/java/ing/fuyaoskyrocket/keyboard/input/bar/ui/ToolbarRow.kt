// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.bar.ui

import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.input.bar.ui.idle.ButtonsBarUi
import splitties.dimensions.dp
import kotlin.math.roundToInt

/** Keep both ends fixed and round cumulative boundaries within the scrollable middle. */
internal fun toolbarSlots(width: Int, middleCount: Int, minimum: Int): IntArray {
    val slots = IntArray(middleCount + 2) { minimum }
    val middleWidth = width - 2 * minimum
    if (middleCount == 0 || middleWidth <= minimum * middleCount) return slots
    fun edge(i: Int) = (middleWidth.toDouble() * i / middleCount).roundToInt()
    for (i in 1..middleCount) slots[i] = edge(i) - edge(i - 1)
    return slots
}

/** Reserve the edge controls and at least one usable middle target in a narrow window. */
internal fun barSideInset(width: Int, requested: Int, reserved: Int) =
    requested.coerceIn(0, ((width - reserved) / 2).coerceAtLeast(0))

/** Equal distances between icon centers, including the two fixed-width anchors. */
internal fun middleGutter(width: Int, count: Int, slot: Int): Int =
    if (count < 2) 0 else ((width - (count + 2) * slot).coerceAtLeast(0) / (2f * (count + 1))).roundToInt()

internal class ToolbarRow(
    context: Context, private val start: ToolButton, body: View, private val end: ToolButton,
    private val buttons: ButtonsBarUi,
    private val inset: Int = AppPrefs.getInstance().keyboard.toolbarInset.getValue(),
    private val minimum: Int = AppPrefs.getInstance().keyboard.toolbarSlotWidth.getValue(),
    iconSize: Int = AppPrefs.getInstance().keyboard.toolbarIconSize.getValue()
) : LinearLayout(context) {
    var drag: PanelDrag? = null

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        drag?.dispatch(event) { super.dispatchTouchEvent(it) } ?: super.dispatchTouchEvent(event)

    init {
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        start.alignInToolbar(iconSize)
        buttons.alignIcons(iconSize)
        end.alignInToolbar(iconSize)
        // The scrollable clipboard suggestions need a bounded width on every measure pass.
        isBaselineAligned = false
        gravity = Gravity.CENTER_VERTICAL
        addView(start, dp(44), LayoutParams.MATCH_PARENT)
        addView(body, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(end, dp(44), LayoutParams.MATCH_PARENT)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val slot = dp(minimum.coerceIn(44, 64)).coerceAtMost(maxOf(width / 3, dp(44)))
        val side = barSideInset(width, dp(inset.coerceIn(0, 72)), 3 * slot)
        setPadding(side, 0, side, 0)
        val count = buttons.visibleCount
        val widthInside = width - 2 * side
        val gutter = middleGutter(widthInside, count, slot)
        val slots = toolbarSlots(widthInside - 2 * gutter, count, slot)
        // The animator only swaps the middle content. Both edge slots keep their expanded geometry.
        start.layoutParams.width = slots.first()
        end.layoutParams.width = slots.last()
        buttons.setSlots(slots, gutter)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
