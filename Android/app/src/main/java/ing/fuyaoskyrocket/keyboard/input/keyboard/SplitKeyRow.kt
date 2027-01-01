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

/** Use physical sides even in RTL. Limit thumb reach on tablets, and keep the pad centered.
 * A gap has neither a View nor a hit target. Cumulative rounding keeps adjacent slots flush. */
internal fun KeyboardRow.splitSpans(width: Int, density: Float): List<KeySpan> = buildList {
    val hand = minOf((width * if (center.isEmpty()) .38f else .36f).roundToInt(), (300 * density).roundToInt())
    val gutter = minOf(width / 48, (12 * density).roundToInt())
    val pad = minOf((width - 2 * (hand + gutter)).coerceAtLeast(0), (180 * density).roundToInt())

    fun group(keys: List<KeyDef>, start: Int, size: Int) {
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

    group(left, 0, hand)
    group(center, (width - pad) / 2, pad)
    group(right, width - hand, hand)
}

@SuppressLint("ViewConstructor") // Programmatic IME views require the active layout and theme.
internal class SplitKeyRow(
    context: Context, private val row: KeyboardRow, create: (KeyDef) -> KeyView
) : ViewGroup(context) {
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
            spans = row.splitSpans(width, resources.displayMetrics.density)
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
