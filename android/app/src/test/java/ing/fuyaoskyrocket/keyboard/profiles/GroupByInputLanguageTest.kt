// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.profiles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class GroupByInputLanguageTest {
    private data class Scheme(val name: String, val value: String)

    private fun schemes(vararg pairs: Pair<String, String>): List<Scheme> =
        pairs.map { (name, value) -> Scheme(name, value) }

    private fun titleOf(tag: String, displayLocale: Locale): String {
        val chinese = displayLocale.language.equals("zh", ignoreCase = true)
        val open = if (chinese) "（" else " ("
        val close = if (chinese) "）" else ")"
        return Locale.forLanguageTag(tag).getDisplayName(displayLocale) + open + tag + close
    }

    @Test
    fun customSchemeNamesWithSameLanguageAreMerged() {
        val display = Locale.SIMPLIFIED_CHINESE
        val items = schemes(
            "原生拼音" to "zh-Hans-CN",
            "Rime 朙月" to "zh-Hans-CN",
            "缺失资源" to "zh-Hans-CN"
        )

        val groups = groupByInputLanguage(items, display, "其他", Scheme::value)

        assertEquals(1, groups.size)
        assertEquals("zh-Hans-CN", groups[0].tag)
        assertEquals(titleOf("zh-Hans-CN", display), groups[0].title)
        assertEquals(items, groups[0].items)
    }

    @Test
    fun aliasesAreNormalizedIntoOneGroup() {
        val display = Locale.SIMPLIFIED_CHINESE
        val items = schemes(
            "别名一" to "zh-CN",
            "别名二" to "zh-Hans-CN",
            "别名三" to "zh_Hans_CN"
        )

        val groups = groupByInputLanguage(items, display, "其他", Scheme::value)

        assertEquals(1, groups.size)
        assertEquals("zh-Hans-CN", groups[0].tag)
        assertEquals(items, groups[0].items)
        assertEquals(titleOf("zh-Hans-CN", display), groups[0].title)
    }

    @Test
    fun titlesFollowDisplayLanguageAndKeepScriptAndRegionDistinct() {
        val items = schemes("同名" to "zh-Hans-CN", "同名" to "zh-Hant-TW", "同名" to "yue-Hant-HK")
        for (display in listOf(Locale.SIMPLIFIED_CHINESE, Locale.ENGLISH)) {
            val groups = groupByInputLanguage(items, display, "Other", Scheme::value).associateBy { it.tag }
            assertEquals(items.map { it.value }.toSet(), groups.keys)
            for (item in items) assertEquals(titleOf(item.value, display), groups.getValue(item.value).title)
        }
    }

    @Test
    fun unknownItemsFallIntoUndGroupPlacedLastWithOtherTitle() {
        val display = Locale.ENGLISH
        val known = Scheme("英文", "en-US")
        val blank = Scheme("空白", "")
        val broken = Scheme("坏值", "!!not-a-language!!")

        val groups = groupByInputLanguage(
            listOf(blank, known, broken), display, "Other languages", Scheme::value
        )

        assertEquals("Other languages", groups.last().title)
        assertEquals("und", groups.last().tag)
        assertEquals(listOf(blank, broken), groups.last().items)
        assertEquals("en-US", groups.first().tag)
        assertEquals(listOf(known), groups.first().items)
    }

    @Test
    fun groupsAreSortedByCollatorWithinOriginalItemOrderPreserved() {
        val display = Locale.ENGLISH
        val first = Scheme("en-1", "en-US")
        val second = Scheme("fr-1", "fr-FR")
        val third = Scheme("en-2", "en-US")
        val fourth = Scheme("ja-1", "ja-JP")

        val groups = groupByInputLanguage(
            listOf(second, first, fourth, third), display, "Other", Scheme::value
        )

        assertEquals(listOf("en-US", "fr-FR", "ja-JP"), groups.map { it.tag })
        assertEquals(listOf(first, third), groups[0].items)
        assertEquals(listOf(second), groups[1].items)
        assertEquals(listOf(fourth), groups[2].items)
    }

    @Test
    fun emptyInputYieldsNoGroups() {
        val groups = groupByInputLanguage(
            emptyList<Scheme>(), Locale.SIMPLIFIED_CHINESE, "其他", Scheme::value
        )
        assertTrue(groups.isEmpty())
    }
}
