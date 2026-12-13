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
