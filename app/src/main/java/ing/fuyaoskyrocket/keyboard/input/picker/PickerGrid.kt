// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.picker

internal fun pickerRows(key: PickerWindow.Key, landscape: Boolean, configured: Int = if (landscape) 3 else 4): Int =
    (configured.coerceIn(2, 6) - if (key == PickerWindow.Key.Emoticon) 1 else 0).coerceAtLeast(2)

internal fun pickerBaseSize(key: PickerWindow.Key) = when (key) {
    PickerWindow.Key.Emoji -> 23.5f
    PickerWindow.Key.Symbol -> 21f
    PickerWindow.Key.Emoticon -> 19f
}

/** Each category starts at the top of a column. Padding is never interactive. */
internal class PickerGrid(groups: List<List<String>>, val rows: Int) {
    val starts = IntArray(groups.size)
    val cells = buildList<String?> {
        groups.forEachIndexed { category, group ->
            while (size % rows != 0) add(null)
            starts[category] = size
            addAll(group)
        }
    }

    fun representative(category: Int): String? = cells.getOrNull(starts[category])

    fun category(position: Int) = starts.indexOfLast { it <= position }.coerceAtLeast(0)
    fun position(category: Int, offset: Int = 0): Int {
        val start = starts[category]
        val end = starts.getOrNull(category + 1) ?: cells.size
        return (start + offset).coerceIn(start, maxOf(start, end - 1))
    }
}

internal class EmojiKeywords(lines: Sequence<String>) {
    private val words = buildMap<String, String> {
        for (line in lines) {
            if (line.isBlank()) continue
            val (symbols, tags) = line.split('\t', limit = 2)
            for (symbol in symbols.split(' ')) {
                val key = key(symbol)
                put(key, get(key).orEmpty() + " " + tags.lowercase())
            }
        }
    }

    private fun key(symbol: String) = symbol.replace("\uFE0F", "")

    operator fun contains(symbol: String) = words.containsKey(key(symbol))

    fun search(query: String, catalog: List<String>, names: Map<String, String> = emptyMap()): List<String> {
        val tokens = query.trim().lowercase().split(' ').filter { it.isNotBlank() }
        if (tokens.isEmpty()) return catalog
        return catalog.filter { symbol ->
            val tags = words[key(symbol)].orEmpty()
            val name = names[symbol].orEmpty()
            tokens.all { it in tags || it in name }
        }
    }
}
