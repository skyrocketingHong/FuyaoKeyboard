// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data.emoji

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.text.TextRunShaper
import java.io.File

internal object EmojiFont {
    fun open(file: File, style: EmojiResource): Typeface {
        require(style != EmojiResource.Unicode)
        // Font.Builder maps the file. Keep large bitmap tables off the managed heap.
        val font = Font.Builder(file).build()
        val face = Typeface.CustomFallbackBuilder(FontFamily.Builder(font).build()).build()
        checkGlyph(font, face, style != EmojiResource.Monochrome)
        return face
    }

    // A successful Typeface build alone can mask an unsupported bitmap table or a system fallback.
    private fun checkGlyph(font: Font, face: Typeface, color: Boolean) {
        val sample = "😀"
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; textSize = 48f }
        val run = TextRunShaper.shapeTextRun(sample, 0, sample.length, 0, sample.length, 0f, 0f, false, paint)
        check(run.glyphCount() == 1 && run.getGlyphId(0) != 0 &&
            run.getFont(0).sourceIdentifier == font.sourceIdentifier)
        val bitmap = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        try {
            Canvas(bitmap).drawText(sample, 8f, 56f, paint)
            val pixels = IntArray(80 * 80)
            bitmap.getPixels(pixels, 0, 80, 0, 0, 80, 80)
            check(pixels.any { Color.alpha(it) > 128 })
            check(pixels.any { Color.alpha(it) > 128 && Color.red(it) != Color.blue(it) } == color)
        } finally {
            bitmap.recycle()
        }
    }
}
