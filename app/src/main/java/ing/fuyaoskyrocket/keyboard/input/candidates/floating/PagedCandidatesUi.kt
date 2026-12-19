/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.candidates.floating

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.TextView
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import ing.fuyaoskyrocket.keyboard.core.RimeEvent.PagedCandidateEvent.LayoutHint
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import splitties.views.dsl.core.Ui
import splitties.dimensions.dp
import kotlin.math.abs

class PagedCandidatesUi(
    override val ctx: Context,
    val theme: Theme,
    private val setupTextView: TextView.() -> Unit,
    private val onTouchStart: () -> Unit,
    private val onCandidateClick: (Int, String) -> Unit,
    private val onCandidateAction: (Int, String, View) -> Unit,
    private val onPrevPage: () -> Unit,
    private val onNextPage: () -> Unit
) : Ui {

    private var data = RimeEvent.PagedCandidateEvent.Data.Empty

    private var isVertical = false

    sealed class UiHolder(open val ui: Ui) : RecyclerView.ViewHolder(ui.root) {
        class Candidate(override val ui: LabeledCandidateItemUi) : UiHolder(ui)
        class Pagination(override val ui: PaginationUi) : UiHolder(ui)
    }

    private val candidatesAdapter = object : RecyclerView.Adapter<UiHolder>() {
        override fun getItemCount() =
            data.candidates.size + (if (data.hasPrev || data.hasNext) 1 else 0)

        override fun getItemViewType(position: Int) = if (position < data.candidates.size) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): UiHolder {
            return when (viewType) {
                0 -> UiHolder.Candidate(LabeledCandidateItemUi(ctx, theme, setupTextView))
                else -> UiHolder.Pagination(PaginationUi(ctx, theme)).apply {
                    ui.prevIcon.setOnClickListener {
                        onPrevPage.invoke()
                    }
                    ui.nextIcon.setOnClickListener {
                        onNextPage.invoke()
                    }
                }
            }.apply {
                // assign default LayoutParams, otherwise updateLayoutParams won't work
                ui.root.layoutParams = RecyclerView.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
            }
        }

        override fun onBindViewHolder(holder: UiHolder, position: Int) {
            holder.itemView.updateLayoutParams<RecyclerView.LayoutParams> {
                width = if (isVertical) MATCH_PARENT else WRAP_CONTENT
            }
            when (holder) {
                is UiHolder.Candidate -> {
                    val candidate = data.candidates[position]
                    holder.ui.root.setSingleLine(!isVertical)
                    holder.ui.update(candidate, active = position == data.cursorIndex)
                    holder.ui.root.setOnClickListener {
                        onCandidateClick(position, candidate.text)
                    }
                    holder.ui.root.setOnLongClickListener { v ->
                        onCandidateAction.invoke(position, candidate.text, v)
                        true
                    }
                }
                is UiHolder.Pagination -> {
                    holder.ui.update(data)
                }
            }
        }

        override fun onViewRecycled(holder: UiHolder) {
            if (holder is UiHolder.Candidate) {
                holder.ui.root.setOnClickListener(null)
            }
            super.onViewRecycled(holder)
        }
    }

    private val candidatesLayoutManager = LinearLayoutManager(ctx, RecyclerView.HORIZONTAL, false)

    override val root: RecyclerView = object : RecyclerView(ctx) {
        private var edgeX = 0f
        private var startY = 0f
        private var lastX = 0f

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) onTouchStart()
            if (isVertical) return super.dispatchTouchEvent(event)
            val action = event.actionMasked
            val x = event.x
            if (action == MotionEvent.ACTION_DOWN) {
                startY = event.y
                edgeX = x
                lastX = x
            }
            val dragging = scrollState == SCROLL_STATE_DRAGGING
            val handled = super.dispatchTouchEvent(event)
            if (action == MotionEvent.ACTION_MOVE && x != lastX) {
                val direction = if (x < lastX) 1 else -1
                if (canScrollHorizontally(direction) || (edgeX - x) * direction < 0) edgeX = x
                lastX = x
            } else if (action == MotionEvent.ACTION_UP && dragging) {
                // Keep Rime's page-local numeric shortcuts. Only excess drag at an edge changes pages.
                val drag = (edgeX - x) * if (layoutDirection == View.LAYOUT_DIRECTION_RTL) -1 else 1
                if (abs(drag) > maxOf(ctx.dp(32).toFloat(), abs(event.y - startY))) {
                    if (drag > 0 && data.hasNext) onNextPage()
                    if (drag < 0 && data.hasPrev) onPrevPage()
                }
            }
            return handled
        }
    }.apply {
        isFocusable = false
        keyboardScrollEdge()
        adapter = candidatesAdapter
        layoutManager = candidatesLayoutManager
        overScrollMode = View.OVER_SCROLL_NEVER
        itemAnimator = null
    }

    @SuppressLint("NotifyDataSetChanged")
    fun update(
        data: RimeEvent.PagedCandidateEvent.Data,
        orientation: FloatingCandidatesOrientation
    ) {
        val vertical = when (orientation) {
            FloatingCandidatesOrientation.Automatic -> data.layoutHint == LayoutHint.Vertical
            else -> orientation == FloatingCandidatesOrientation.Vertical
        }
        if (this.data == data && isVertical == vertical) return
        val reset = vertical != isVertical || !this.data.candidates.contentEquals(data.candidates)
        this.data = data
        isVertical = vertical
        root.stopScroll()
        candidatesLayoutManager.orientation = if (vertical) RecyclerView.VERTICAL else RecyclerView.HORIZONTAL
        candidatesAdapter.notifyDataSetChanged()
        if (reset) candidatesLayoutManager.scrollToPositionWithOffset(0, 0)
        else if (data.cursorIndex in data.candidates.indices) root.scrollToPosition(data.cursorIndex)
    }
}
