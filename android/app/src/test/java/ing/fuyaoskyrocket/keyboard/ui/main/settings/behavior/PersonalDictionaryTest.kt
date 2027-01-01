// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import android.text.InputType
import android.view.inputmethod.EditorInfo
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlags
import ing.fuyaoskyrocket.keyboard.lm.*
import org.junit.Assert.*
import org.junit.Test

class PersonalDictionaryTest {
    private fun word(
        text: String, reading: String = "", choice: Choice = Choice.Normal,
        manual: Boolean = false, count: Long = 0, recent: Long = 0, added: Long = 0,
        inDictionary: Boolean? = null
    ) = PersonalWord(learningId(text), text,
        WordDetail("pinyin", listOf(reading).filter(String::isNotBlank), manual, false, added, Stamp(),
            inDictionary = inDictionary),
        count, recent, choice, emptySet())

    @Test fun searchFindsAllReadingsAndMatchesBeyondTheFirstScreen() {
        val target = word("你好", "ni hao", manual = true)
        val records = OrderedWords(List(150) { word("词$it") } + target, WordOrder.Recent)
        for (query in listOf(" 好 ", "ni hao", "nihao", "nihc", "64426")) {
            assertEquals(listOf(target), records.matchingWords(query, WordFilter.All))
        }
        assertTrue(records.matchingWords("不存在", WordFilter.All).isEmpty())
    }

    @Test fun filtersBySourceAndStateWithoutDuplicatingPinnedWords() {
        val manual = word("添加", manual = true, choice = Choice.Pin)
        val learned = word("学习", count = 2, recent = 11)
        val ignored = word("忽略", choice = Choice.Ignore)
        val records = OrderedWords(listOf(manual, learned, ignored), WordOrder.Recent)
        fun filter(filter: WordFilter, since: Long = 0L) =
            records.matchingWords("", filter, since).toSet()
        assertEquals(setOf(manual), filter(WordFilter.Manual))
        assertEquals(setOf(learned, ignored), filter(WordFilter.Learned))
        assertEquals(setOf(manual), filter(WordFilter.Pinned))
        assertEquals(setOf(ignored), filter(WordFilter.Ignored))
        assertEquals(setOf(learned), filter(WordFilter.All, 11L))
        assertTrue(filter(WordFilter.All, 12L).isEmpty())
    }

    @Test fun dictionaryFiltersUseConfirmedOriginsAndKeepLegacyRecordsUnclassified() {
        val selected = word("你好", "ni hao", count = 3, recent = 15, inDictionary = true)
        val composed = word("你好世界", "ni hao shi jie", count = 6, recent = 11, inDictionary = false)
        val old = word("世界", "shi jie", count = 9, recent = 10)
        val unused = word("手动", manual = true)
        val records = OrderedWords(listOf(selected,composed,old,unused), WordOrder.Count)
        assertEquals(listOf(old,composed,selected,unused), records.matchingWords("", WordFilter.All))
        assertEquals(listOf(selected), records.matchingWords("你好", WordFilter.Dictionary))
        assertEquals(listOf(composed), records.matchingWords("nihao", WordFilter.Unlisted))
        assertTrue(records.matchingWords("", WordFilter.Unlisted, 12L).isEmpty())
    }

    @Test fun largeListsReuseTheirOrderAndObsoleteSearchesCanStopEarly() {
        val template = word("用词", "yong ci")
        val words = OrderedWords(List(20_000) { template }, WordOrder.Added)
        val all = words.matchingWords("", WordFilter.All)
        assertSame(all, words.matchingWords(" ", WordFilter.All))
        var checks = 0
        assertThrows(kotlinx.coroutines.CancellationException::class.java) {
            words.matchingWords("unmatched", WordFilter.All) {
                if (++checks == 2) throw kotlinx.coroutines.CancellationException()
            }
        }
        assertEquals(2, checks)
        assertEquals(all, words.matchingWords("yongci", WordFilter.Learned))
    }

    @Test fun orderingUsesTheSelectedMetric() {
        val first = word("乙", "yi", added = 10, recent = 50, count = 2)
        val second = word("丙", "bing", added = 20, recent = 40, count = 4)
        val records = listOf(first, second)
        fun sorted(order: WordOrder) = OrderedWords(records, order).matchingWords("", WordFilter.All)
        assertEquals(first, sorted(WordOrder.Recent).first())
        assertEquals(second, sorted(WordOrder.Count).first())
        assertEquals(second, sorted(WordOrder.Added).first())
        assertEquals(second, sorted(WordOrder.Reading).first())
        assertEquals(second, sorted(WordOrder.Text).first())
    }

    @Test fun searchesAndDraftsCannotTeachTheWordBeingEdited() {
        for (action in listOf(EditorInfo.IME_ACTION_SEARCH, EditorInfo.IME_ACTION_NEXT, EditorInfo.IME_ACTION_DONE)) {
            val flags = dictionaryImeOptions(action)
            assertEquals(action, flags and EditorInfo.IME_MASK_ACTION)
            assertEquals(ModelAccess.Blocked, modelAccess(InputType.TYPE_CLASS_TEXT, flags,
                CapabilityFlags.DefaultFlags, false, emptyList()))
        }
    }

    @Test fun readingEditorKeepsSyllableBoundariesAndRemovesDuplicates() {
        assertEquals(listOf("chong qing", "zhong qing", "cq"),
            readingList("chong qing， zhong qing, cq\nchong qing  "))
        assertTrue(readingList("  , ，\n").isEmpty())
    }
}
