/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.candidates.horizontal

import android.view.View
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.input.bar.ExpandButtonStateMachine.BooleanKey.ExpandedCandidatesEmpty
import ing.fuyaoskyrocket.keyboard.input.bar.ExpandButtonStateMachine.TransitionEvent.ExpandedCandidatesUpdated
import ing.fuyaoskyrocket.keyboard.input.bar.KawaiiBarComponent
import ing.fuyaoskyrocket.keyboard.input.broadcast.InputBroadcastReceiver
import ing.fuyaoskyrocket.keyboard.input.candidates.CandidateViewHolder
import ing.fuyaoskyrocket.keyboard.input.dependency.UniqueViewComponent
import ing.fuyaoskyrocket.keyboard.input.dependency.context
import ing.fuyaoskyrocket.keyboard.input.dependency.inputView
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp

class HorizontalCandidateComponent :
    UniqueViewComponent<HorizontalCandidateComponent, RecyclerView>(), InputBroadcastReceiver {

    private val context by manager.context()
    private val theme by manager.theme()
    private val inputView by manager.inputView()
    private val bar: KawaiiBarComponent by manager.must()
    private var loading: Job? = null
    private var lastOffset: Int? = null
    internal val canExpand get() = lastOffset?.let { it >= 0 } == true

    internal fun refreshExpanded() {
        val offset = expandedOffset(layout.findFirstCompletelyVisibleItemPosition(),
            layout.findLastCompletelyVisibleItemPosition(), adapter.total)
        if (lastOffset == offset) return
        lastOffset = offset
        bar.expandButtonStateMachine.push(ExpandedCandidatesUpdated, ExpandedCandidatesEmpty to (offset < 0))
    }

    private fun prefetch() {
        if (!view.isAttachedToWindow || loading?.isActive == true) return
        val strip = adapter.strip
        val offset = strip.requestOffset(layout.findLastVisibleItemPosition()) ?: return
        val limit = 32
        loading = inputView.service.lifecycleScope.launch {
            val page = inputView.rimeConnection.runOnReady { getCandidates(offset, limit) }
            if (adapter.strip !== strip || !view.isAttachedToWindow) return@launch
            strip.append(offset, page, limit)
            if (page.isNotEmpty()) adapter.notifyItemRangeInserted(offset, page.size)
            else refreshExpanded()
        }
    }

    val adapter: HorizontalCandidateViewAdapter by lazy {
        object : HorizontalCandidateViewAdapter(theme) {
            override fun onBindViewHolder(holder: CandidateViewHolder, position: Int) {
                super.onBindViewHolder(holder, position)
                holder.itemView.applyStripWidth(view.width - view.paddingStart, itemCount)
                holder.itemView.setOnClickListener {
                    val index = holder.bindingAdapterPosition
                    val expected = holder.candidate.text
                    if (index >= 0) inputView.service.postRimeJob { select(index, expected) }
                }
                holder.itemView.setOnLongClickListener {
                    val index = holder.bindingAdapterPosition
                    if (index < 0) return@setOnLongClickListener false
                    inputView.showCandidateActionMenu(index, holder.candidate.text, holder.ui.root)
                    true
                }
            }
        }
    }

    private val layout by lazy { LinearLayoutManager(context, RecyclerView.HORIZONTAL, false) }

    override val view: RecyclerView by lazy {
        object : RecyclerView(context) {
            override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
                if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) inputView.service.freezeModelOrder()
                return super.dispatchTouchEvent(event)
            }
        }.apply {
            id = R.id.candidate_view
            itemAnimator = null
            adapter = this@HorizontalCandidateComponent.adapter
            layoutManager = this@HorizontalCandidateComponent.layout
            styleStrip()
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                refreshExpanded()
                post { prefetch() }
            }
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dx != 0) prefetch()
                }

                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    if (newState == RecyclerView.SCROLL_STATE_IDLE) refreshExpanded()
                }
            })
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) { loading?.cancel() }
            })
        }
    }

    override fun onCandidateUpdate(data: RimeEvent.CandidateListEvent.Data) {
        loading?.cancel()
        view.stopScroll()
        lastOffset = null
        adapter.updateCandidates(data.candidates, data.total)
        layout.scrollToPositionWithOffset(0, 0)
        if (data.candidates.isEmpty()) refreshExpanded()
    }
}

internal fun View.applyStripWidth(available: Int, count: Int) {
    minimumWidth = stripMinimum(available, count, dp(44), dp(56),
        AppPrefs.getInstance().keyboard.horizontalCandidateStyle.getValue())
}

internal fun stripMinimum(width: Int, count: Int, min: Int, autoMax: Int, mode: HorizontalCandidateMode): Int {
    val slot = width / count.coerceAtLeast(1)
    return when (mode) {
        HorizontalCandidateMode.NeverFillWidth -> min
        HorizontalCandidateMode.AutoFillWidth -> slot.coerceIn(min, autoMax)
        HorizontalCandidateMode.AlwaysFillWidth -> maxOf(min, slot)
    }
}

internal fun RecyclerView.styleStrip() {
    isHorizontalFadingEdgeEnabled = true
    setFadingEdgeLength(dp(18))
    itemAnimator = null
}
