// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.view.ViewGroup
import kotlin.math.roundToInt

internal data class KeySpan(val start: Int, val end: Int) {
    val width get() = end - start
}

internal data class SplitBands(val hand: Int, val center: Int)

/** The keys, backdrop and toolbar must all use the width inside the safe side insets.
 * On narrow screens share the available space in six, three and six columns. */
internal fun splitKeyboardBands(width: Int, density: Float, numbers: Boolean): SplitBands {
    val gutter = minOf(width / 48, (12 * density).roundToInt())
    val preferred = (width * .26f).roundToInt().coerceIn((264 * density).roundToInt(), (300 * density).roundToInt())
    val limit = if (numbers) (width - 2 * gutter) * 2 / 5 else (width * .44f).roundToInt()
    val hand = minOf(preferred, limit)
    val center = if (numbers) minOf(hand / 2, width - 2 * (hand + gutter)) else 0
    return SplitBands(hand, center)
}

/** Use physical sides even in RTL. Limit thumb reach on tablets, and keep the pad centered.
 * A gap has neither a View nor a hit target. Cumulative rounding keeps adjacent slots flush. */
internal fun KeyboardRow.splitSpans(
    width: Int, density: Float, numbers: Boolean = center.isNotEmpty()
): List<KeySpan> = buildList {
    val (hand, pad) = splitKeyboardBands(width, density, numbers)
    // Keep the six-column thumb reach on every letter row. Function keys retain
    // their normal proportions, so the shorter right rows leave room towards the gap.
    val indent = (hand * (letterInset ?: 0f) / 6).roundToInt()
    fun handWidth(keys: List<KeyDef>) = if (letterInset == null) hand.toDouble()
        else hand * keys.sumOf { it.percentWidth.toDouble() } / .6

    fun group(keys: List<KeyDef>, start: Int, size: Double) {
        if (keys.isEmpty()) return
        val weight = keys.sumOf { it.percentWidth.toDouble() }
        var consumed = 0.0
        var x = start
        for (key in keys) {
            consumed += key.percentWidth
            val end = start + (size * consumed / weight).roundToInt()
            add(KeySpan(x, end))
            x = end
        }
    }

    val rightWidth = handWidth(right)
    group(left, indent, handWidth(left))
    group(center, (width - pad) / 2, pad.toDouble())
    group(right, width - indent - rightWidth.roundToInt(), rightWidth)
}

@SuppressLint("ViewConstructor") // Programmatic IME views require the active layout and theme.
internal class SplitKeyRow(
    context: Context, private val row: KeyboardRow, create: (KeyDef) -> KeyView
) : ViewGroup(context) {
    private val numbers = context.landscapeLayout() == LandscapeLayout.SplitNumbers
    private var lastWidth = -1
    private var spans = emptyList<KeySpan>()

    init {
        id = View.generateViewId()
        isMotionEventSplittingEnabled = true
        for (key in row.left + row.center + row.right) addView(create(key))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        if (lastWidth != width) {
            spans = row.splitSpans(width, resources.displayMetrics.density, numbers)
            lastWidth = width
        }
        val rowHeight = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
        spans.forEachIndexed { index, span ->
            getChildAt(index).measure(MeasureSpec.makeMeasureSpec(span.width, MeasureSpec.EXACTLY), rowHeight)
        }
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        spans.forEachIndexed { index, span -> getChildAt(index).layout(span.start, 0, span.end, height) }
    }
}
