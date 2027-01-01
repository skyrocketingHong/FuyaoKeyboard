// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.core

/** Rime formats the preedit (e.g. "ni hao") but stores a byte offset into the raw input.
 * Keep matching ends exact and interpolate only inside a transformed segment. */
internal fun rawCaretBytes(display: String, raw: String, position: Int): Int {
    val source = raw.codePoints().toArray()
    val formatted = display.codePoints().toArray()
    val target = position.coerceIn(0, formatted.size)
    if (target == 0) return 0
    if (target == formatted.size) return raw.toByteArray().size
    var left = 0
    var start = 0
    while (left < target && start < source.size) {
        if (formatted[left] == source[start]) start++
        else if (!isSeparator(formatted[left])) break
        left++
    }
    var right = formatted.size
    var end = source.size
    while (right > target && end > start) {
        if (formatted[right - 1] == source[end - 1]) end--
        else if (!isSeparator(formatted[right - 1])) break
        right--
    }
    val index = when {
        left == target -> start
        right == target -> end
        else -> start + ((target - left).toLong() * (end - start) / (right - left)).toInt()
    }
    return raw.substring(0, raw.offsetByCodePoints(0, index)).toByteArray().size
}

private fun isSeparator(value: Int) = Character.isWhitespace(value) || value == 39 || value == 0x2019
