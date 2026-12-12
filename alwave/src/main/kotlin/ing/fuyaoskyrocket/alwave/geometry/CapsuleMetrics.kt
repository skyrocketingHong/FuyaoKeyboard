// SPDX-License-Identifier: MIT
package ing.fuyaoskyrocket.alwave.geometry

import kotlin.math.min

/** Logical Android dimensions in dp. Height and width expansion are fractions. */
data class CapsuleStyle(
    val width: Float = 4f,
    val spacing: Float = 3f,
    val maxHeightRatio: Float = .9f,
    val widthExpansion: Float = .145f
) {
    init {
        require(width in .1f..1000f && spacing in 0f..1000f)
        require(maxHeightRatio in 0f..1f && widthExpansion in 0f..1f)
    }
}

internal class CapsuleMetrics(width: Int, height: Int, val count: Int, density: Float, val style: CapsuleStyle) {
    val centerY = height * .5f
    val maxHeight = height * style.maxHeightRatio
    private val scale = min(density, min(
        width / ((count + style.widthExpansion) * style.width + (count - 1) * style.spacing),
        maxHeight / (style.width * (1 + style.widthExpansion))
    ))
    val base = style.width * scale
    val stride = (style.width + style.spacing) * scale
    val first = (width - (count - 1) * stride) / 2
    fun barWidth(value: Float) = base * (1 + style.widthExpansion * value)
    fun barHeight(value: Float) = base + (maxHeight - base) * value
}
