// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.clipboard

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import java.util.BitSet
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Rebuild from the pre-drag selection so reversing never flips a word twice. */
internal fun dragRange(before: BitSet, start: Int, end: Int): BitSet =
    (before.clone() as BitSet).apply {
        set(minOf(start, end), maxOf(start, end) + 1, !before[start])
    }

internal fun startsWordDrag(dx: Float, dy: Float, held: Boolean): Boolean =
    held || abs(dx) > abs(dy)

/** Keep only laid-out cells. Hit testing uses the list's coordinates, including during auto-scroll. */
internal class WordSelection {
    val cells = mutableMapOf<Int, LayoutCoordinates>()
    private var viewport: LayoutCoordinates? = null

    private fun hit(point: Offset, nearest: Boolean = false): Int? {
        val list = viewport?.takeIf { it.isAttached } ?: return null
        var closest: Int? = null
        var distance = Float.MAX_VALUE
        for ((index, cell) in cells) {
            if (!cell.isAttached) continue
            val rect = list.localBoundingBoxOf(cell, clipBounds = false)
            if (rect.contains(point)) return index
            if (nearest) {
                val dx = point.x - point.x.coerceIn(rect.left, rect.right)
                val dy = point.y - point.y.coerceIn(rect.top, rect.bottom)
                val d = dx * dx + dy * dy
                if (d < distance) {
                    distance = d
                    closest = index
                }
            }
        }
        return closest
    }

    fun gestures(
        list: LazyListState, topPx: Int, bottomPx: Int, selection: () -> BitSet, update: (BitSet) -> Unit
    ): Modifier = Modifier.onGloballyPositioned { viewport = it }.pointerInput(list, topPx, bottomPx) {
        val edge = 22.dp.toPx()
        val speed = 420.dp.toPx()
        coroutineScope {
            val scope = this
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val bottom = (size.height - bottomPx).toFloat()
                if (down.position.y < topPx || down.position.y >= bottom) return@awaitEachGesture
                val start = hit(down.position) ?: return@awaitEachGesture
                val before = selection()
                var current = -1
                var pointer = down.position
                var scrolling: Job? = null
                var completed = false
                fun extend() {
                    val point = Offset(pointer.x, pointer.y.coerceIn(topPx.toFloat(), bottom - 1f))
                    val end = hit(point, nearest = true) ?: return
                    if (end != current) {
                        current = end
                        update(dragRange(before, start, end))
                    }
                }
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.singleOrNull { it.id == down.id } ?: break
                        if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                        pointer = change.position
                        if (scrolling == null) {
                            if (!change.pressed) break // Let toggleable handle a tap and accessibility clicks.
                            val delta = pointer - down.position
                            if (delta.getDistance() < viewConfiguration.touchSlop) continue
                            val held = change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis
                            if (!startsWordDrag(delta.x, delta.y, held)) break
                            scrolling = scope.launch {
                                var last = withFrameNanos { it }
                                while (isActive) {
                                    val now = withFrameNanos { it }
                                    val dt = ((now - last) / 1_000_000_000f).coerceAtMost(.05f)
                                    last = now
                                    val zone = minOf(edge, (bottom - topPx) / 4f)
                                    val weight = when {
                                        pointer.y < topPx + zone -> (pointer.y - topPx - zone) / zone
                                        pointer.y > bottom - zone -> (pointer.y - bottom + zone) / zone
                                        else -> continue
                                    }
                                    if (list.scrollBy(weight.coerceIn(-1f, 1f) * speed * dt) != 0f) extend()
                                }
                            }
                        }
                        change.consume()
                        extend()
                        if (!change.pressed) {
                            completed = true
                            break
                        }
                    }
                } finally {
                    scrolling?.cancel()
                    if (scrolling != null && !completed) update(before)
                }
            }
        }
    }
}
