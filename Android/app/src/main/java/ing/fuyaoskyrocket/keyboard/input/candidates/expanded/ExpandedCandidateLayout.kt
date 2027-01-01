/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.candidates.expanded

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.isVisible
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.PanelDockBinding
import ing.fuyaoskyrocket.keyboard.input.PanelSegments
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.panelLabel
import splitties.dimensions.dp

internal fun canDockStrokes(width: Int, height: Int, minimum: Int): Boolean =
    height >= minimum && width >= (STROKES.length + 2) * minimum

internal class ExpandedCandidateLayout(
    context: Context, theme: Theme, titleInsetPx: Int, choose: (CandidateFilter) -> Unit,
    stroke: (String) -> Unit, erase: () -> Unit, more: () -> Unit
) : ExpandedGrid(
    context, theme, titleInsetPx,
    PanelSegments(context, theme, CandidateFilter.entries.map { context.getString(it.label) }) {
        choose(CandidateFilter.entries[it])
    }, 42
) {
    private val empty = context.panelLabel(theme, "", 15f)
    private val next = context.panelLabel(theme, context.getString(R.string.filter_more)).apply {
        isVisible = false
        setOnClickListener { more() }
    }
    private val prefixLabel = context.panelLabel(theme, "", 15f)
    private val clearIcon = ImageView(context).apply {
        setImageResource(R.drawable.ic_ms_close)
        setColorFilter(theme.keyTextColor)
    }
    private val prefixButton = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(prefixLabel, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(clearIcon, dp(16), dp(16))
        setOnClickListener { stroke("") }
    }
    private val strokeBar = LinearLayout(context).apply {
        isBaselineAligned = false
        addView(prefixButton, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1.55f))
        for (symbol in STROKES) {
            addView(context.panelLabel(theme, symbol.toString(), 20f).apply {
                setOnClickListener { stroke(symbol.toString()) }
            }, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
        addView(ToolButton(context, R.drawable.ic_ms_backspace, theme).apply {
            contentDescription = context.getString(R.string.backspace)
            setOnClickListener { erase() }
        }, dp(44), LayoutParams.MATCH_PARENT)
    }

    private val controls = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        // A tap between controls must never select a candidate behind the footer.
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(next, LayoutParams.MATCH_PARENT, dp(38))
        addView(strokeBar, LayoutParams.MATCH_PARENT, dp(42))
    }

    private var showStrokes = true
    private val docked get() = strokeBar.parent !== controls
    private val binding = PanelDockBinding(this, { w, h -> canDockStrokes(w, h, dp(32)) }, ::placeStrokes)

    fun bindDock(target: FrameLayout?) = binding.bind(target)

    private fun placeStrokes(target: FrameLayout?) {
        val minimum = dp(32)
        val parent = target ?: controls
        if (strokeBar.parent === parent) return
        (strokeBar.parent as ViewGroup).removeView(strokeBar)
        // Reserve a minimum for all seven actions before distributing spare width.
        for (index in 0 until strokeBar.childCount) {
            val params = strokeBar.getChildAt(index).layoutParams as LinearLayout.LayoutParams
            val eraseKey = index == strokeBar.childCount - 1
            params.width = when {
                target != null -> minimum
                eraseKey -> dp(44)
                else -> 0
            }
            params.weight = when {
                index == 0 -> 1.55f
                eraseKey && target == null -> 0f
                else -> 1f
            }
        }
        parent.addView(strokeBar, LayoutParams.MATCH_PARENT, if (target != null) LayoutParams.MATCH_PARENT else dp(42))
        updateStrokes()
    }

    override fun reveal(progress: Float) {
        super.reveal(progress)
        updateStrokes()
    }

    private fun updateStrokes() {
        // The dock is outside the reveal clip. Do not leave live keys in it
        // during a cancelled drag, in Emoji mode or after the panel closes.
        strokeBar.isVisible = showStrokes && (!docked || extensions.alpha == 1f)
    }

    init {
        id = R.id.expanded_candidate_view
        addView(empty, LayoutParams(LayoutParams.MATCH_PARENT, dp(32), Gravity.CENTER))
        addView(controls, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    }

    private val adapter get() = recyclerView.adapter as? ExpandedCandidatesAdapter
    override val firstItem get() = adapter?.firstWordPosition ?: 0
    override val rowHeightDp get() = adapter?.rowHeightDp ?: super.rowHeightDp
    override val footerHeight get() = (if (next.isVisible) next.layoutParams.height else 0) +
        (if (!docked && strokeBar.isVisible) strokeBar.layoutParams.height else 0)

    override fun onListInsets(top: Int, bottom: Int) {
        (controls.layoutParams as LayoutParams).bottomMargin = dock
        adapter?.updateInsets(top, bottom)
        empty.translationY = (titleInsetPx - footerHeight - dock) / 2f
    }

    fun updateFilter(mode: CandidateFilter, prefix: String) {
        tabs.select(mode.ordinal)
        showStrokes = mode != CandidateFilter.Emoji
        updateStrokes()
        prefixLabel.text = if (prefix.isEmpty()) context.getString(R.string.first_stroke)
            else (if (prefix.length > 6) "…" else "") + prefix.takeLast(6)
        clearIcon.isVisible = prefix.isNotEmpty()
        prefixButton.isEnabled = prefix.isNotEmpty()
        prefixButton.contentDescription = if (prefix.isEmpty()) null else "$prefix, " + context.getString(R.string.clear)
    }

    private var checkContinuation = false

    private val showContinuation = Runnable {
        if (checkContinuation && isAttachedToWindow && !recyclerView.hasPendingAdapterUpdates() &&
            !recyclerView.canScrollVertically(1) && atTop) {
            checkContinuation = false
            next.isVisible = true
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (checkContinuation) recyclerView.post(showContinuation)
    }

    fun status(noResults: Boolean, loading: Boolean, canLoad: Boolean, failed: Boolean = false, manual: Boolean = false) {
        empty.isVisible = noResults && !failed
        empty.setText(if (loading) R.string.loading else R.string.filter_empty)
        // Scrollable results prefetch at the end. Sparse filters need a manual
        // continuation even if no cells in the current batch match.
        recyclerView.removeCallbacks(showContinuation)
        next.isVisible = failed || manual
        checkContinuation = !loading && !failed && canLoad && !manual
        if (checkContinuation) recyclerView.post(showContinuation)
        next.setText(if (failed) R.string.rime_retry else R.string.filter_more)
    }
}
