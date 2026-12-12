// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.keyboard

/** Measured in pixels after removing the outer key-face insets. */
internal data class HintLayout(val edge: Int, val size: Int, val stacked: Boolean) {
    val labelInset get() = if (stacked) edge + size else edge
    val trailing get() = if (stacked) 0 else size
}

internal fun hintLayout(
    availableHeight: Int, verticalMargin: Int, gap: Int, hintSize: Int, lineHeight: Float?
): HintLayout {
    val height = availableHeight.coerceAtLeast(0)
    val edge = minOf(verticalMargin + gap, height / 6)
    val size = minOf(hintSize, (height - 2 * edge) / 3).coerceAtLeast(1)
    val stacked = lineHeight != null && height - 2 * (size + edge) >= lineHeight + 2 * gap
    return HintLayout(edge, size, stacked)
}
