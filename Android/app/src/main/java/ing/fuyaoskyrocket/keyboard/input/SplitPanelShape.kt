// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input

import ing.fuyaoskyrocket.keyboard.input.keyboard.splitKeyboardBands
import ing.fuyaoskyrocket.keyboard.utils.continuousRadius

/** Pixel coordinates relative to the keyboard, including the safe space outside both hands. */
internal data class SplitPanelShape(
    val sidePx: Int,
    val keysTop: Int,
    val keysBottom: Int,
    val numbers: Boolean
)

internal data class PanelRegion(
    val left: Int, val top: Int, val right: Int, val bottom: Int,
    val radius: Float, val allCorners: Boolean, val rim: Boolean = true
) {
    val width get() = (right - left).toFloat()
    val height get() = (bottom - top).toFloat()
}

/** The tint, edge, View outline and SurfaceView use identical, non-overlapping regions.
 * A reparented backdrop may be taller than the keyboard. Only the last region grows. */
internal fun panelRegions(
    width: Int, height: Int, density: Float, cornerPx: Float, allCorners: Boolean, split: SplitPanelShape?
): List<PanelRegion> {
    if (width <= 0 || height <= 0) return emptyList()
    if (split == null) return listOf(PanelRegion(0, 0, width, height,
        continuousRadius(width.toFloat(), height.toFloat(), cornerPx), allCorners))

    val side = split.sidePx.coerceIn(0, width / 2)
    val available = width - 2 * side
    val bands = splitKeyboardBands(available, density, split.numbers)
    val hand = (side + bands.hand).coerceIn(0, width / 2)
    val bottom = split.keysBottom.coerceIn(0, height)
    val top = split.keysTop.coerceIn(0, bottom)
    // Small panels leave little room between corner keys and the outer edge.
    val corner = cornerPx.coerceIn(6f * density, 12f * density)
    return buildList {
        if (hand > 0 && bottom > 0) {
            val radius = continuousRadius(hand.toFloat(), bottom.toFloat(), corner)
            add(PanelRegion(0, 0, hand, bottom, radius, true))
            add(PanelRegion(width - hand, 0, width, bottom, radius, true))
        }
        if (split.numbers && bottom > top && bands.center > 0) {
            val x = side + (available - bands.center) / 2
            val radius = continuousRadius(bands.center.toFloat(), (bottom - top).toFloat(), corner)
            add(PanelRegion(x, top, x + bands.center, bottom, radius, true))
        }
        if (height > bottom) add(PanelRegion(0, bottom, width, height, 0f, false, rim = false))
    }
}
