// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data.clipboard

import ing.fuyaoskyrocket.keyboard.KeyboardApplication
import ing.fuyaoskyrocket.keyboard.R
import java.io.InputStream
import java.nio.ByteBuffer

internal val clipboardNouns = lazy {
    KeyboardApplication.getInstance().resources.openRawResource(R.raw.clipboard_nouns).use(::ClipboardNouns)
}

/** Sorted, longest first. Only read the packaged index on a background worker for Chinese text. */
internal class ClipboardNouns(input: InputStream) {
    private class Block(val width: Int, val words: String) {
        fun matches(text: String, start: Int): Boolean {
            var low = 0
            var high = words.length / width
            while (low < high) {
                val mid = (low + high) ushr 1
                var i = 0
                while (i < width && words[mid * width + i] == text[start + i]) i++
                if (i == width) return true
                if (words[mid * width + i] < text[start + i]) low = mid + 1 else high = mid
            }
            return false
        }
    }

    private val blocks = buildList {
        val data = ByteBuffer.wrap(input.readBytes())
        while (data.hasRemaining()) {
            val width = data.int
            val size = data.int * width * 2
            add(Block(width, String(data.array(), data.position(), size, Charsets.UTF_16BE)))
            data.position(data.position() + size)
        }
    }

    fun longest(text: String, start: Int, end: Int): Int {
        var length = 0
        while (length < blocks.first().width && start + length < end &&
            text[start + length] in '\u3400'..'\u9fff') length++
        return blocks.firstOrNull { it.width <= length && it.matches(text, start) }?.width ?: 0
    }
}
