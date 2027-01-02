// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.profiles

import java.text.Collator
import java.util.Locale

internal data class LanguageGroup<T>(val tag: String, val title: String, val items: List<T>)

/** Group by the language binding, independently of the engine, profile name or keyboard layout. */
internal fun <T> groupByInputLanguage(
    items: List<T>, displayLocale: Locale, other: String, tag: (T) -> String
): List<LanguageGroup<T>> {
    val byTag = items.groupBy { inputLanguageTag(tag(it)) ?: "und" }
    val collator = Collator.getInstance(displayLocale)
    val groups = byTag.map { (key, entries) ->
        val name = if (key == "und") other else Locale.forLanguageTag(key).getDisplayName(displayLocale)
        val title = when {
            key == "und" -> other
            displayLocale.language == "zh" -> "$name（$key）"
            else -> "$name ($key)"
        }
        LanguageGroup(key, title, entries)
    }
    val (und, known) = groups.partition { it.tag == "und" }
    return known.sortedWith { a, b -> collator.compare(a.title, b.title) } + und
}
