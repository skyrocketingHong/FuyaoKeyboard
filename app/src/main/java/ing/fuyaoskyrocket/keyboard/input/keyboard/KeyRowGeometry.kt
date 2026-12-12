// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.keyboard

import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import kotlin.math.roundToInt

internal data class KeyRowGeometry(
    val skin: KeyboardSkin, val top: Int = 0, val bottom: Int = 0, val groupInset: Int = 0
)

/** Large Classic spacing must leave room for the key even on a short or very narrow row. */
internal fun fitKeyMargin(requested: Int, size: Int, minimumFace: Int): Int =
    requested.coerceIn(0, ((size - minimumFace) / 2).coerceAtLeast(0))

/** Divide the gaps over the touch rows so equal rows have equal faces and both outer edges are flush. */
internal fun keyRowGeometry(
    skin: KeyboardSkin, index: Int, count: Int, landscape: Boolean, density: Float,
    startsWithShift: Boolean = false
): KeyRowGeometry {
    if (skin == KeyboardSkin.Classic || count == 1) return KeyRowGeometry(skin)
    val gapDp = when {
        landscape -> 6
        skin == KeyboardSkin.Apple -> 11
        else -> 10
    }
    val gap = (gapDp * density).roundToInt()
    fun share(row: Int) = (gap * row.toFloat() / count).roundToInt()
    val groupInset = if (skin == KeyboardSkin.Apple && startsWithShift) (6 * density).roundToInt() else 0
    return KeyRowGeometry(skin, share(index), gap - share(index + 1), groupInset)
}
