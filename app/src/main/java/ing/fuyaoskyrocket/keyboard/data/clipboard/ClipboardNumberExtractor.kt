// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data.clipboard

private val digitRun = Regex("""\p{Nd}+""")

internal fun extractClipboardNumbers(text: String, masked: Boolean): List<String> {
    if (masked) return emptyList()
    val numbers = digitRun.findAll(text)
        .map { it.value }
        .distinct()
        .take(6)
        .toList()
    return if (numbers.size == 1 && text.trim() == numbers.first()) emptyList() else numbers
}
