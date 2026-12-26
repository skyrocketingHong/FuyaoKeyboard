// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.bar.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.SparseArray
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.MainThread

/** Normalized center of the painted pixels in a square toolbar asset. */
internal data class ToolbarIconCenter(val x: Float, val y: Float)

internal fun toolbarInkCenter(pixels: IntArray, side: Int): ToolbarIconCenter {
    var left = side
    var right = -1
    var top = side
    var bottom = -1
    for (y in 0 until side) {
        for (x in 0 until side) {
            // Ignore nearly transparent antialiasing fringes.
            if ((pixels[y * side + x] ushr 24) < 32) continue
            left = minOf(left, x)
            right = maxOf(right, x)
            top = minOf(top, y)
            bottom = y
        }
    }
    if (right < left) return ToolbarIconCenter(.5f, .5f)
    // Each pixel occupies [x, x+1), including the last occupied pixel.
    return ToolbarIconCenter((left + right + 1) / (2f * side), (top + bottom + 1) / (2f * side))
}

/** All toolbar assets are static vectors. Measure once before tint or rotation,
 * cache only the coordinates and mirror the result at placement time. */
internal object ToolbarIcons {
    private const val SIDE = 128
    private val centers = SparseArray<ToolbarIconCenter>()

    @MainThread
    fun center(context: Context, @DrawableRes id: Int): ToolbarIconCenter {
        centers[id]?.let { return it }
        val icon = checkNotNull(context.getDrawable(id)).mutate()
        icon.layoutDirection = View.LAYOUT_DIRECTION_LTR
        icon.setBounds(0, 0, SIDE, SIDE)
        val bitmap = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(SIDE * SIDE)
        try {
            icon.draw(Canvas(bitmap))
            bitmap.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        } finally {
            bitmap.recycle()
        }
        return toolbarInkCenter(pixels, SIDE).also { centers.put(id, it) }
    }
}
