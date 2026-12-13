/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.candidates.expanded

import android.view.ViewGroup
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.candidates.CandidateItemUi
import ing.fuyaoskyrocket.keyboard.input.candidates.CandidateViewHolder

open class PagingCandidateViewAdapter(val theme: Theme) :
    PagingDataAdapter<IndexedValue<CandidateWord>, CandidateViewHolder>(diffCallback) {

    companion object {
        private val diffCallback = object : DiffUtil.ItemCallback<IndexedValue<CandidateWord>>() {
            override fun areItemsTheSame(oldItem: IndexedValue<CandidateWord>, newItem: IndexedValue<CandidateWord>) =
                oldItem.index == newItem.index
            override fun areContentsTheSame(oldItem: IndexedValue<CandidateWord>, newItem: IndexedValue<CandidateWord>) =
                oldItem.value == newItem.value
        }
    }

    var offset = 0
        private set

    fun refreshWithOffset(offset: Int) {
        this.offset = offset
        refresh()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CandidateViewHolder {
        return CandidateViewHolder(CandidateItemUi(parent.context, theme))
    }

    override fun onBindViewHolder(holder: CandidateViewHolder, position: Int) {
        val candidate = getItem(position)
        if (candidate == null) holder.clear() else holder.update(candidate.index, candidate.value)
    }
}
