// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.skins

/** Physical dimensions are in dp. The host owns hit boxes, editor actions and preferences. */
data class SkinDesign(
    val radius: Float,
    val gap: Int, val landscapeGap: Int,
    val top: Int, val landscapeTop: Int,
    val bottom: Int = 0, val shiftInset: Int = 0,
    val letterWeight: Int, val functionWeight: Int
)

/** One immutable snapshot per keyboard. Dimensions scale the skin's own geometry. */
data class KeyAppearance(
    val horizontal: Float = 1f, val vertical: Float = 1f, val corners: Float = 1f,
    val icons: Float = 1f, val opacity: Float = 1f,
    val normalWeight: Int, val functionWeight: Int,
    val shadow: Boolean, val rim: Boolean, val ripple: Boolean
) {
    fun radius(base: Float, shorterSide: Float): Float =
        (base * corners).coerceIn(0f, shorterSide.coerceAtLeast(0f) * .5f)
}
