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

/** Divide a fitting toolbar between both hands without putting a button over the open middle.
 * If one hand runs out of space the original scrollable strip is kept on the leading side. */
internal fun splitToolbarSlots(hand: Int, count: Int, slot: Int): IntArray? {
    if (count < 2 || hand < (1 + (count + 1) / 2) * slot) return null
    val widths = IntArray(count + 2) { slot }
    val first = (count + 1) / 2
    fun share(start: Int, length: Int) {
        fun edge(index: Int) = ((hand - slot) * index.toDouble() / length).roundToInt()
        for (i in 0 until length) widths[start + i] = edge(i + 1) - edge(i)
    }
    share(1, first)
    share(1 + first, count - first)
    return widths
}

internal class ToolbarRow(
    context: Context, private val start: ToolButton, body: View, private val end: ToolButton,
    private val buttons: ButtonsBarUi,
    private val inset: Int = AppPrefs.getInstance().keyboard.toolbarInset.getValue(),
    private val minimum: Int = AppPrefs.getInstance().keyboard.toolbarSlotWidth.getValue(),
    iconSize: Int = AppPrefs.getInstance().keyboard.toolbarIconSize.getValue()
) : LinearLayout(context) {
    var drag: PanelDrag? = null
    var splitHand = 0
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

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
        val hand = splitHand.coerceIn(0, width / 2)
        val limit = if (hand == 0) width / 3 else hand / 2
        val slot = dp(minimum.coerceIn(44, 64)).coerceAtMost(maxOf(limit, dp(44)))
        val side = barSideInset(if (hand == 0) width else hand, dp(inset.coerceIn(0, 72)),
            if (hand == 0) 3 * slot else 2 * slot)
        setPadding(side, 0, side, 0)
        val count = buttons.visibleCount
        val spread = if (hand > 0 && buttons.root.visibility == VISIBLE)
            splitToolbarSlots(hand - side, count, slot) else null
        val gap = if (hand == 0 || spread != null) 0 else (width - hand - slot).coerceAtLeast(0)
        val widthInside = width - gap - 2 * side
        val gutter = if (spread == null) middleGutter(widthInside, count, slot) else 0
        val slots = spread ?: toolbarSlots(widthInside - 2 * gutter, count, slot)
        // The animator only swaps the middle content. Both edge slots keep their expanded geometry.
        start.layoutParams.width = slots.first()
        (end.layoutParams as LayoutParams).apply {
            this.width = slots.last()
            leftMargin = if (this@ToolbarRow.layoutDirection == LAYOUT_DIRECTION_RTL) 0 else gap
            rightMargin = gap - leftMargin
        }
        buttons.setSlots(slots, gutter, if (spread == null) 0 else (count + 1) / 2, width - 2 * hand)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
