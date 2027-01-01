// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.core

import ing.fuyaoskyrocket.keyboard.nativeime.NativeWord

/** Only the unconfirmed tail is decoded. A partial choice never edits the host. */
internal class NativeComposition {
    private data class Segment(val code: String, val text: String, val reading: String)
    private val locked = ArrayDeque<Segment>()
    var raw = ""
        private set
    var caret = 0
        private set
    var page = 0
        private set
    val prefix get() = locked.joinToString("") { it.text }
    val code get() = locked.joinToString("") { it.code } + raw
    val preedit get() = prefix + raw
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
        if (locked.isNotEmpty() && (caret == 0 || caret == raw.length)) {
            val last = locked.removeLast()
            reset(last.code + raw)
        } else if (caret > 0) reset(raw.removeRange(caret - 1, caret), caret - 1)
        return true
    }

    fun delete() {
        if (caret < raw.length) reset(raw.removeRange(caret, caret + 1), caret)
    }

    fun move(position: Int) {
        while (locked.isNotEmpty() && position < prefix.length) {
            val last = locked.removeLast()
            reset(last.code + raw, 0)
        }
        caret = (position - prefix.length).coerceIn(0, raw.length)
    }

    fun replace(result: List<NativeWord>) {
        words = result.filter { it.consumed in 1..raw.length && it.text.isNotEmpty() }
            .distinctBy { it.text to it.consumed }
        page = 0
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
        locked.addLast(Segment(raw.dropLast(tail.length), item.text, item.reading))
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
