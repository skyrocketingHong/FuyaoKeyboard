// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.keyboard

import kotlin.math.roundToInt

/** Pixels relative to the visible face. Opposite insets are always equal, even for one hint. */
internal data class HintLayout(
    val stacked: Boolean,
    val edge: Int,
    val width: Int,
    val height: Int,
    val side: Int,
    val shortcutSize: Int,
    val labelHorizontalInset: Int,
    val labelVerticalInset: Int
)

internal fun hintLayout(
    availableWidth: Int,
    availableHeight: Int,
    lineHeight: Float,
    density: Float,
    hintScale: Float,
    shortcut: Boolean = false,
    preferCorner: Boolean = false
): HintLayout {
    fun px(dp: Float) = (dp * density).roundToInt()
    val width = availableWidth.coerceAtLeast(0)
    val height = availableHeight.coerceAtLeast(0)
    val side = minOf(px(1f), width / 8)
    val innerWidth = width - 2 * side
    val gap = minOf(px(.5f), height / 8)
    val preferred = px(9f * hintScale)
    // Spend the outer padding before scaling hints. A large font must not force corner
    // placement on a normal row. AutoScaleTextView fits the actual glyphs into each box.
    val center = (lineHeight * .8f).roundToInt().coerceAtMost(height * 11 / 20).coerceAtLeast(px(12f))
    val slot = (height - center) / 2 - gap
    val stacked = !preferCorner && slot >= minOf(preferred, px(6f))
    val room = if (stacked) slot else height / 2
    val hintHeight = minOf(room, preferred)
    val edge = minOf(px(2f), room - hintHeight)
    val icon = if (shortcut) minOf(hintHeight, innerWidth / 3) else 0
    val hintWidth = if (stacked) innerWidth - 2 * icon else minOf(innerWidth / 4, hintHeight * 2)
    return HintLayout(
        stacked, edge, hintWidth, hintHeight, side, icon,
        labelHorizontalInset = if (stacked) side else side + maxOf(icon, hintWidth),
        labelVerticalInset = if (stacked) edge + hintHeight + gap else gap
    )
}

internal const val CLASSIC_HINT_DP = 10.666667f

/** Fcitx places the alternate below the letter, or in the upper right on short rows. */
internal fun classicHintLayout(width: Int, height: Int, density: Float, scale: Float, corner: Boolean): HintLayout {
    fun px(dp: Float) = (dp * density).roundToInt()
    val w = width.coerceAtLeast(0)
    val h = height.coerceAtLeast(0)
    val side = if (corner) minOf(px(4f), w / 6) else 0
    val edge = if (corner) 0 else minOf(px(2f), h / 8)
    val hint = minOf(px(CLASSIC_HINT_DP * scale), h * 2 / 5)
    return HintLayout(!corner, edge, if (corner) minOf(w / 3, hint) else w, hint, side, 0,
        labelHorizontalInset = 0, labelVerticalInset = if (corner) 0 else hint + edge)
}
