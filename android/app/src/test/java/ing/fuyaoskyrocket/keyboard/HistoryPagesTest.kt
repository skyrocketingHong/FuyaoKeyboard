// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class HistoryPagesTest {
    private fun word(id: String, text: String = "row-$id") = PersonalWord(id, text,
        WordDetail("pinyin", listOf("ni hao"), false, false, 0L, Stamp()), 1L, 0L, Choice.Normal, emptySet())
    private fun ids(n: Int) = (0 until n).map { "id$it" }

    @Test fun firstPageOnlyLoadsSixty() = runBlocking {
        val all = ids(200)
        val words = all.associateWith { word(it) }
        val loaded = mutableListOf<List<String>>()
        var windows = 0
        val pages = HistoryPages("", { offset, limit ->
            windows++
            HistoryWindow(all.drop(offset).take(limit), if (offset + limit >= all.size) null else offset + limit)
        }, { batch, query -> loaded += batch; assertNull(query); batch.map { words.getValue(it) } })
        val page = pages.next()
        assertEquals(HistoryPages.PAGE, page.items.size)
        assertEquals(all.take(60), page.items.map { it.id })
        assertTrue(page.more)
        assertEquals(listOf(all.take(60)), loaded)
        assertEquals(1, windows)
    }

    @Test fun pagesKeepOrderAndDeduplicate() = runBlocking {
        val unique = ids(1101)
        val words = unique.associateWith { word(it) }
        val loaded = mutableListOf<String>()
        val pages = HistoryPages("", { offset, limit ->
            val batch = unique.drop(offset).take(limit)
            HistoryWindow(batch, if (offset + batch.size >= unique.size) null else offset + batch.size)
        }, { batch, _ -> loaded += batch; batch.map { words.getValue(it) } })
        val seen = mutableListOf<String>()
        var more = true
        while (more) {
            val page = pages.next()
            assertTrue(page.items.size <= HistoryPages.PAGE)
            seen += page.items.map { it.id }
            more = page.more
        }
        assertEquals(unique, seen)
        assertEquals(unique, loaded)
    }

    @Test fun searchReturnsDeepHitsAcrossPages() = runBlocking {
        val all = ids(5000)
        val hits = all.subList(4510, 4580)
        val words = all.associateWith { if (it in hits) word(it, "needle") else word(it) }
        val query = PersonalWordQuery("needle").also { assertTrue(words.getValue(hits.first()).matches(it)) }
        val batches = mutableListOf<Int>()
        var deepest = 0
        val pages = HistoryPages("needle", { offset, limit ->
            deepest = maxOf(deepest, offset)
            val batch = all.drop(offset).take(limit)
            HistoryWindow(batch, if (offset + batch.size >= all.size) null else offset + batch.size)
        }, { batch, q ->
            batches += batch.size
            batch.map { words.getValue(it) }.filter { it.matches(checkNotNull(q)) }
        })
        val found = mutableListOf<String>()
        var more = true
        var guard = 0
        while (more && guard++ < 10) {
            val page = pages.next()
            assertTrue(page.items.size <= HistoryPages.PAGE && page.items.all { it.matches(query) })
            found += page.items.map { it.id }
            more = page.more
        }
        assertEquals(hits, found)
        assertTrue(deepest >= 4096 && batches.isNotEmpty() && batches.all { it <= 128 })
        assertFalse(more)
    }

    @Test fun selectAllAcrossPagesAndEmptyWindow() = runBlocking {
        val all = ids(130)
        var loads = 0
        val pages = HistoryPages("", { offset, _ ->
            if (offset == 0) HistoryWindow(all.take(60), 60)
            else if (offset == 60) HistoryWindow(emptyList(), 120)
            else HistoryWindow(all.drop(120), null)
        }, { _, _ -> loads++; emptyList() })
        assertEquals((all.take(60) + all.drop(120)).toSet(), pages.matchingIds())
        assertEquals(0, loads)
    }

    @Test fun selectingAllSearchHitsIncludesUnloadedResults() = runBlocking {
        val all = ids(350)
        val pages = HistoryPages("命中", { _, _ -> HistoryWindow(all, null) }, { batch, search ->
            batch.map { word(it, if (it == all.last() || it == all.first()) "命中" else "别的") }
                .filter { it.matches(checkNotNull(search)) }
        })
        assertEquals(setOf(all.first(), all.last()), pages.matchingIds())
    }

    @Test fun cancellationStopsWindowing() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var loads = 0
        val pages = HistoryPages("", { _, _ ->
            started.complete(Unit)
            awaitCancellation()
        }, { _, _ -> loads++; emptyList() })
        val job = launch { pages.next() }
        started.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(0, loads)
    }
}
