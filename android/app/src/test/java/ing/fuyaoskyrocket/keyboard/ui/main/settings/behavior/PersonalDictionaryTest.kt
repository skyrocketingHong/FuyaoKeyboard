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
            assertEquals(listOf(target), records.matchingWords(query))
        }
        assertTrue(records.matchingWords("不存在").isEmpty())
    }

    @Test fun historyShowsAllSourcesAndPinsTogetherInAStableOrder() {
        val selected = word("你好","ni hao",count = 3,recent = 15,inDictionary = true)
        val composed = word("你好世界","ni hao shi jie",count = 6,recent = 11,inDictionary = false)
        val migrated = word("世界","shi jie",count = 9)
        val manual = word("添加",manual = true,choice = Choice.Pin)
        val ignored = word("隐藏",choice = Choice.Ignore)
        val rows = listOf(selected,composed,migrated,manual,ignored)
        val words = OrderedWords(rows,WordOrder.Count)
        assertEquals(listOf(migrated,composed,selected,manual,ignored), words.matchingWords(""))
        assertTrue(ignored.preferenceOnly)
        assertFalse(manual.preferenceOnly)
        val pinned = word("一",choice = Choice.Pin)
        assertTrue(pinned.preferenceOnly)
        assertEquals(listOf(manual,pinned),OrderedWords(listOf(pinned,manual),WordOrder.Count).matchingWords(""))
        assertEquals(listOf(composed,selected), words.matchingWords("nihao"))
        assertEquals(rows.toSet(), OrderedWords(rows,WordOrder.Recent).matchingWords("").toSet())
    }

    @Test fun addingFromHistoryDoesNotRenameOrRemoveTheOriginalEntry() {
        val selected = word("你好","ni hao",choice = Choice.Pin,count = 9)
        val draft = WordDraft(DictionaryLanguage.Mandarin,selected)
        assertNull(draft.previous)
        assertEquals("ni hao",draft.reading)
        val saved = word("测试","ce shi",manual = true)
        assertEquals(saved.id,WordDraft(DictionaryLanguage.Mandarin,saved).previous)
        val legacy = PersonalWord(learningId("历史"),"历史",
            WordDetail("pinyin",listOf("li shi"),false,false,0,Stamp(),review=true),80,0,Choice.Normal,emptySet())
        val entries = listOf(legacy,saved)
        assertEquals(listOf(saved,legacy),OrderedWords(entries,WordOrder.Count,history=false).matchingWords(""))
        assertEquals(entries,OrderedWords(entries,WordOrder.Count,history=true).matchingWords(""))
    }

    @Test fun progressReportsOnlyMeasuredTotalsAndCommitCannotBeCancelled() {
        assertNull(ImportProgress(ImportStage.Preparing).fraction)
        assertNull(ImportProgress(ImportStage.Reading, 20).fraction)
        assertEquals(.25f,ImportProgress(ImportStage.Merging, 25,100).fraction)
        assertEquals(1f,ImportProgress(ImportStage.Merging, 101,100).fraction)
        assertTrue(ImportProgress(ImportStage.Merging, 64,100).canCancel)
        assertFalse(ImportProgress(ImportStage.Committing).canCancel)
    }

    @Test fun largeListsReuseTheirOrderAndObsoleteSearchesCanStopEarly() {
        val template = word("用词", "yong ci")
        val words = OrderedWords(List(20_000) { template }, WordOrder.Count)
        val all = words.matchingWords("")
        assertSame(all, words.matchingWords(" "))
        var checks = 0
        assertThrows(kotlinx.coroutines.CancellationException::class.java) {
            words.matchingWords("unmatched") {
                if (++checks == 2) throw kotlinx.coroutines.CancellationException()
            }
        }
        assertEquals(2, checks)
        assertEquals(all, words.matchingWords("yongci"))
    }

    @Test fun orderingUsesTheSelectedMetric() {
        val first = word("乙", "yi", added = 10, recent = 50, count = 2)
        val second = word("丙", "bing", added = 20, recent = 40, count = 4)
        val records = listOf(first, second)
        fun sorted(order: WordOrder) = OrderedWords(records, order).matchingWords("")
        assertEquals(first, sorted(WordOrder.Recent).first())
        assertEquals(second, sorted(WordOrder.Count).first())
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
