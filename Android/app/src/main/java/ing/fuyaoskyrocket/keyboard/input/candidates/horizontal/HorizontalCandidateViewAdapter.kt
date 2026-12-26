/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.candidates.horizontal

import ing.fuyaoskyrocket.keyboard.input.candidates.CandidateStyle
import ing.fuyaoskyrocket.keyboard.input.candidates.candidateStyle
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs

import android.annotation.SuppressLint
import android.view.ViewGroup
import androidx.annotation.CallSuper
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.candidates.CandidateItemUi
import ing.fuyaoskyrocket.keyboard.input.candidates.CandidateViewHolder
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.wrapContent

open class HorizontalCandidateViewAdapter internal constructor(
    val theme: Theme, private val appearance: CandidateStyle = AppPrefs.getInstance().keyboard.candidateStyle()
) :
    RecyclerView.Adapter<CandidateViewHolder>() {

    internal var strip = CandidateStrip(emptyArray(), 0)
        private set

    val total get() = strip.total

    @SuppressLint("NotifyDataSetChanged")
    fun updateCandidates(data: Array<CandidateWord>, total: Int) {
        strip = CandidateStrip(data, total)
        notifyDataSetChanged()
    }

    override fun getItemCount() = strip.words.size

    @CallSuper
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CandidateViewHolder {
        val ui = CandidateItemUi(parent.context, theme, appearance)
        ui.root.apply { layoutParams = RecyclerView.LayoutParams(wrapContent, matchParent) }
        return CandidateViewHolder(ui)
    }

    @CallSuper
    override fun onBindViewHolder(holder: CandidateViewHolder, position: Int) {
        holder.update(position, strip.words[position])
    }

    @CallSuper
    override fun onViewRecycled(holder: CandidateViewHolder) {
        holder.clear()
    }

}
