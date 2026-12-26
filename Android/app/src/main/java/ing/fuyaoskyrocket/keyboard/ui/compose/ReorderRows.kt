// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.compose

import ing.fuyaoskyrocket.ui.AppUiTheme
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import ing.fuyaoskyrocket.ui.component.FuyaoIcon
import ing.fuyaoskyrocket.ui.component.FuyaoSettingsSurface
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import ing.fuyaoskyrocket.keyboard.R
import kotlin.math.abs

/** Cross adjacent row centres. Wrapped labels may make each row a different height. */
internal fun reorderTarget(heights: IntArray, start: Int, distance: Float): Int {
    var target = start
    var remaining = abs(distance)
    val step = if (distance > 0) 1 else -1
    while (target + step in heights.indices) {
        val adjacent = heights[target + step]
        if (adjacent <= 0 || remaining < adjacent * .5f) break
        remaining -= adjacent
        target += step
    }
    return target
}

/** Keep child identity and layout stable while dragging. Persist one move on release. */
@Composable
internal fun <T : Any> ReorderRows(
    items: List<T>, scroll: ScrollState, enabled: Boolean, label: @Composable (T) -> String,
    move: (T, Int) -> Unit, row: @Composable RowScope.(T) -> Unit
) {
    val heights = remember(items) { IntArray(items.size) }
    var from by remember(items, enabled) { mutableIntStateOf(-1) }
    var distance by remember(items) { mutableFloatStateOf(0f) }
    val currentMove by rememberUpdatedState(move)
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val to = if (from >= 0) reorderTarget(heights, from, distance) else -1
    fun drag(delta: Float) {
        if (from !in heights.indices) return
        val above = heights.take(from).sum()
        distance = (distance + delta).coerceIn(-above.toFloat(), (heights.sum() - above - heights[from]).toFloat())
    }
    LaunchedEffect(from) {
        if (from < 0) return@LaunchedEffect
        while (from >= 0) {
            withFrameNanos {
                if (from !in heights.indices) return@withFrameNanos
                val layout = coordinates?.takeIf { it.isAttached } ?: return@withFrameNanos
                val bounds = layout.boundsInWindow()
                val y = layout.positionInWindow().y + heights.take(from).sum() + distance
                val edge = heights[from] * .7f
                val delta = when {
                    y < bounds.top + edge && distance < 0 -> -edge * .15f
                    y + heights[from] > bounds.bottom - edge && distance > 0 -> edge * .15f
                    else -> 0f
                }
                if (delta != 0f) drag(scroll.dispatchRawDelta(delta))
            }
        }
    }
    val colors = AppUiTheme.palette
    Column(Modifier.fillMaxWidth().onGloballyPositioned { coordinates = it }) {
        items.forEachIndexed { index, item -> key(item) {
            val active = index == from
            val name = label(item)
            val up = stringResource(R.string.rime_move_up, name)
            val down = stringResource(R.string.rime_move_down, name)
            val description = stringResource(R.string.sort_handle, name)
            val offset = when {
                active -> distance
                index > from && index <= to -> -heights[from].toFloat()
                index < from && index >= to -> heights[from].toFloat()
                else -> 0f
            }
            Row(Modifier.fillMaxWidth().onSizeChanged { heights[index] = it.height }
                .zIndex(if (active) 1f else 0f)
                .graphicsLayer { translationY = offset }
                .FuyaoSettingsSurface()
                .then(if (active) Modifier.background(colors.secondarySurface) else Modifier),
                verticalAlignment = Alignment.CenterVertically) {
                val ink = if (active) colors.accent else colors.muted
                Box(Modifier.size(44.dp).semantics {
                    contentDescription = description
                    if (enabled) customActions = buildList {
                        if (index > 0) add(CustomAccessibilityAction(up) { currentMove(item, -1); true })
                        if (index < items.lastIndex) add(CustomAccessibilityAction(down) { currentMove(item, 1); true })
                    }
                }.pointerInput(items, enabled) {
                    if (!enabled) return@pointerInput
                    detectVerticalDragGestures(
                        onDragStart = { distance = 0f; from = index },
                        onDragCancel = { from = -1 },
                        onDragEnd = {
                            val target = reorderTarget(heights, index, distance)
                            from = -1
                            if (target != index) currentMove(item, target - index)
                        }
                    ) { change, dy -> change.consume(); drag(dy) }
                }, contentAlignment = Alignment.Center) {
                    FuyaoIcon(ImageVector.vectorResource(R.drawable.ic_ms_drag_indicator), null, tint = ink)
                }
                row(item)
            }
        } }
    }
}
