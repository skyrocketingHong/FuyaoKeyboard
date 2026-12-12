// SPDX-License-Identifier: MIT
package ing.fuyaoskyrocket.alwave.view

import android.graphics.*
import kotlin.math.*

/** Creates a 96 px center crop with the reference three-pass box blur and dark-cover
 * floor. Use a software bitmap. May run on a worker. The returned shader owns its
 * thumbnail, never the original. Supply the target square size and center in px. */
fun artworkShader(source: Bitmap, size: Float, centerX: Float, centerY: Float, radius: Int = 12): BitmapShader {
    require(size.isFinite() && size > 0 && radius in 0..96)
    val n = 96
    val crop = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
    val side = min(source.width, source.height)
    val x = (source.width - side) / 2
    val y = (source.height - side) / 2
    Canvas(crop).drawBitmap(source, Rect(x, y, x + side, y + side), Rect(0, 0, n, n), Paint(Paint.FILTER_BITMAP_FLAG))
    val pixels = IntArray(n * n)
    val temp = IntArray(n * n)
    crop.getPixels(pixels, 0, n, 0, 0, n, n)
    // Transpose the result so the same pass also handles columns.
    fun blur(src: IntArray, dst: IntArray) {
        for (row in 0 until n) for (col in 0 until n) {
            val left = max(0, col - radius)
            val right = min(n - 1, col + radius)
            var color = 0
            for (shift in 0..24 step 8) {
                var sum = 0
                for (k in left..right) sum += src[row * n + k] ushr shift and 255
                color = color or ((sum / (right - left + 1)) shl shift)
            }
            dst[col * n + row] = color
        }
    }
    repeat(3) {
        blur(pixels, temp)
        blur(temp, pixels)
    }
    for (i in pixels.indices) {
        val c = pixels[i]
        pixels[i] = Color.argb(Color.alpha(c), max(20, Color.red(c)), max(20, Color.green(c)), max(20, Color.blue(c)))
    }
    crop.setPixels(pixels, 0, n, 0, 0, n, n)
    return BitmapShader(crop, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        setLocalMatrix(Matrix().apply {
            setScale(size / n, size / n)
            postTranslate(centerX - size / 2, centerY - size / 2)
        })
    }
}
