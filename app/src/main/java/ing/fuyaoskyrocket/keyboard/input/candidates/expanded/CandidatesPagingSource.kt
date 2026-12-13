/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.candidates.expanded

import androidx.paging.PagingSource
import androidx.paging.PagingState
import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.daemon.RimeConnection
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.nextCandidatePage

class CandidatesPagingSource(val rimeConnection: RimeConnection, val total: Int, val offset: Int) :
    PagingSource<Int, IndexedValue<CandidateWord>>() {

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, IndexedValue<CandidateWord>> {
        // use candidate index for key, null means load from beginning (with offset)
        val startIndex = params.key ?: offset
        val pageSize = params.loadSize
        val candidates = rimeConnection.runOnReady {
            getCandidates(startIndex, pageSize)
        }
        val nextKey = nextCandidatePage(startIndex, candidates.size, pageSize, total)
        // Paging requests a larger refresh than append. Never prepend into the strip or overlap refresh.
        val items = candidates.mapIndexed { i, word -> IndexedValue(startIndex + i, word) }
        return LoadResult.Page(items, null, nextKey)
    }

    // always reload from beginning
    override fun getRefreshKey(state: PagingState<Int, IndexedValue<CandidateWord>>) = null

}
