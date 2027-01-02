// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.core

import ing.fuyaoskyrocket.keyboard.nativeime.NativeDecoder
import ing.fuyaoskyrocket.keyboard.nativeime.NativeWord

/** Only the unconfirmed tail is decoded. A partial choice never edits the host. */
internal class NativeComposition {
    private data class Segment(val code: String, val text: String, val reading: String, val boundaries: List<Int>, val tail: String)
    val session = NativeDecoder.Session()
    private val locked = ArrayDeque<Segment>()
    var raw = ""
        private set
    var caret = 0
        private set
    var page = 0
        private set
    val prefix get() = locked.joinToString("") { it.text }
    val code get() = locked.joinToString("") { it.code } + raw
    val literal get() = prefix + raw
    private var display = ""
    private var displayOffsets = IntArray(0)
    val preedit get() = prefix + display
    val displayCaret get() = prefix.length + (displayOffsets.getOrNull(caret) ?: caret)
    val empty get() = raw.isEmpty() && locked.isEmpty()
    val whole get() = locked.isEmpty() && raw.isNotEmpty() && caret == raw.length
    var words = emptyList<NativeWord>()
        private set

    fun clear() {
        locked.clear()
        reset("")
    }

    private fun reset(next: String, position: Int = next.length) {
        raw = next
        if (next.isEmpty()) session.clear()
        display = next
        displayOffsets = IntArray(0)
        caret = position
        words = emptyList()
        page = 0
    }

    fun insert(key: Char): Boolean {
        if (code.length >= 128) return false
        reset(raw.substring(0, caret) + key + raw.substring(caret), caret + 1)
        return true
    }

    fun backspace(): Boolean {
        if (empty) return false
        if (locked.isNotEmpty() && (caret == 0 || caret == raw.length && locked.last().tail == raw)) {
            val last = locked.removeLast()
            reset(last.code + raw, last.code.length + caret)
        } else if (caret > 0) reset(raw.removeRange(caret - 1, caret), caret - 1)
        return true
    }

    fun delete() {
        if (caret < raw.length) reset(raw.removeRange(caret, caret + 1), caret)
    }

    /** Touch positions count Unicode code points. A generated space has no corresponding keystroke. */
    fun move(position: Int) {
        val fixed = prefix
        val count = fixed.codePointCount(0, fixed.length)
        if (position >= count) {
            val hit = (position - count).coerceIn(0, display.length)
            caret = if (displayOffsets.isEmpty()) hit else displayOffsets.indexOfFirst { it >= hit }
            return
        }
        var end = count
        while (locked.isNotEmpty()) {
            val last = locked.removeLast()
            val length = last.text.codePointCount(0, last.text.length)
            end -= length
            val at = (position - end).coerceAtLeast(0)
            val offset = if (length == last.boundaries.size) last.boundaries[at] else 0
            reset(last.code + raw, offset)
            if (position >= end) break
        }
    }

    fun step(delta: Int) {
        if (caret == 0 && delta < 0 && locked.isNotEmpty()) {
            val last = locked.removeLast()
            reset(last.code + raw, last.code.length - 1)
        } else caret = (caret + delta).coerceIn(0, raw.length)
    }

    fun replace(result: List<NativeWord>, pinyin: Boolean = result.any { it.boundaries.isNotEmpty() }) {
        words = result.filter { it.consumed in 1..raw.length && it.text.isNotEmpty() }
            .distinctBy { it.text to it.consumed }
        page = 0
        if (!pinyin) {
            display = raw
            displayOffsets = IntArray(0)
            return
        }
        // Use the decoder's raw path, even for abbreviations and unfinished syllables.
        // Reordering the published candidates asynchronously does not change this mapping.
        val path = words.firstOrNull { !it.correction && it.boundaries.isNotEmpty() }
        displayOffsets = IntArray(raw.length + 1)
        display = buildString {
            // Both sides of this visual gap map to the start of the unconfirmed tail.
            if (locked.isNotEmpty() && raw.isNotEmpty() && raw.first() != '\'') append(' ')
            for (i in raw.indices) {
                if (i > 0 && raw[i - 1] != '\'' && raw[i] != '\'' && path != null &&
                    (i == path.consumed || i in path.boundaries)) append(' ')
                displayOffsets[i] = length
                append(if (raw[i] == '\'') ' ' else raw[i])
            }
            displayOffsets[raw.length] = length
        }
    }

    fun turn(delta: Int) {
        page = (page + delta).coerceIn(0, (words.size - 1).coerceAtLeast(0) / PAGE)
    }

    fun reading(item: NativeWord): String? {
        if (item.reading.isBlank() || locked.any { it.reading.isBlank() }) return null
        return (locked.map { it.reading } + item.reading).joinToString(" ")
    }

    /** A non-null result is a complete, single commit. */
    fun choose(item: NativeWord): String? {
        require(item.consumed in 1..raw.length)
        val tail = raw.drop(item.consumed).trimStart('\'')
        if (tail.isEmpty()) return prefix + item.text
        locked.addLast(Segment(raw.dropLast(tail.length), item.text, item.reading, item.boundaries, tail))
        reset(tail)
        return null
    }

    companion object {
        const val PAGE = 9

        fun accepts(method: String, c: Char, composing: Boolean) = when (method) {
            "t9" -> c in '2'..'9' || composing && c == '\''
            "jyutping" -> c in 'a'..'z' || composing && (c in '1'..'6' || c == '\'')
            "romaji" -> c in 'a'..'z' || composing && c in "'-"
            "english" -> c in 'a'..'z' || c in 'A'..'Z' || composing && c == '\''
            else -> c in 'a'..'z' || composing && c == '\''
        }
    }
}
