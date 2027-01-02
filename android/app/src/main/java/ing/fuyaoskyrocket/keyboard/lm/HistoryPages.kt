// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Only opaque IDs and usage statistics participate in ordering. Ciphertext is fetched afterwards
 * for the current page, so a large imported history never fills a cursor with encrypted payloads. */
internal fun historyOrderSql(recent: Boolean, keys: Int = 0): String {
    val order = if (recent) "lastUse DESC, frequency DESC" else "frequency DESC, lastUse DESC"
    val history = WordDetail.IMPORTS or WordDetail.GENERATED
    // Use the existing digests to put exact hits in the first batch. All remaining records
    // still participate in substring matching, without persisting a plaintext search index.
    val exact = if (keys == 0) "" else {
        val marks = List(keys) { "?" }.joinToString(",")
        """(t.id=? OR t.id IN (SELECT word FROM word_alias WHERE code IN ($marks)
            UNION SELECT word FROM word_use WHERE code IN ($marks) AND uses>0)) DESC,"""
    }
    return """WITH usage AS (
            SELECT word, SUM(uses) AS hits, MAX(CASE WHEN uses>0 THEN touched ELSE 0 END) AS lastUse
            FROM word_use WHERE code='' GROUP BY word
        )
        SELECT t.id, (d.word IS NOT NULL AND (d.sources & $history)=0 AND coalesce(u.hits,0)=0) AS extra,
            max(coalesce(d.frequency,0),coalesce(u.hits,0)) AS frequency, coalesce(u.lastUse,0) AS lastUse
        FROM terms t LEFT JOIN word_detail d ON d.word=t.id LEFT JOIN usage u ON u.word=t.id
        WHERE coalesce(d.language,'pinyin')=? AND (d.word IS NULL OR (d.sources & $history)<>0
            OR u.hits>0 OR (d.manual=0 AND (d.sources & ${WordDetail.REVIEW})=0))
        ORDER BY extra, $exact $order, t.id LIMIT ? OFFSET ?"""
}

internal class HistoryWindow(val ids: List<String>, val nextOffset: Int?)
internal class HistoryPage(val items: List<PersonalWord>, val more: Boolean)

/** A single reader owns a cursor position for one language, sort order, search and store revision.
 * It never leaves a SQLite cursor or transaction open while waiting for another scroll event. */
internal class HistoryPages(
    text: String,
    private val window: suspend (offset: Int, limit: Int) -> HistoryWindow,
    private val load: suspend (ids: List<String>, query: PersonalWordQuery?) -> List<PersonalWord>
) {
    private val query = text.trim().takeIf(String::isNotEmpty)?.let(::PersonalWordQuery)
    private var offset: Int? = 0
    private var ids = emptyList<String>()
    private var position = 0
    private val pending = ArrayDeque<PersonalWord>()

    private suspend fun refill(): Boolean {
        while (position == ids.size) {
            val start = offset ?: return false
            currentCoroutineContext().ensureActive()
            val batch = window(start, if (query == null) 512 else 4096)
            ids = batch.ids
            offset = batch.nextOffset
            position = 0
        }
        return true
    }

    suspend fun next(): HistoryPage {
        val rows = ArrayList<PersonalWord>(PAGE)
        while (rows.size < PAGE) {
            currentCoroutineContext().ensureActive()
            if (pending.isEmpty()) {
                if (!refill()) break
                val end = minOf(ids.size, position + if (query == null) PAGE - rows.size else 128)
                pending.addAll(load(ids.subList(position, end), query))
                position = end
            }
            while (pending.isNotEmpty() && rows.size < PAGE) rows.add(pending.removeFirst())
            // Publish the first matches without waiting for a sparse search to finish.
            if (query != null && rows.isNotEmpty()) break
        }
        return HistoryPage(rows, pending.isNotEmpty() || position < ids.size || offset != null)
    }

    /** Called on a separate reader only after an explicit Select all. No word decryption for
     * unfiltered selection and no dependence on which pages have already been displayed. */
    suspend fun matchingIds(): Set<String> {
        val result = linkedSetOf<String>()
        while (refill()) {
            if (query == null) {
                result.addAll(ids)
                position = ids.size
            } else {
                val end = minOf(ids.size, position + 128)
                load(ids.subList(position, end), query).mapTo(result) { it.id }
                position = end
            }
        }
        return result
    }

    companion object { const val PAGE = 60 }
}
