/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.candidates.expanded

import android.content.Context
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import ing.fuyaoskyrocket.keyboard.input.PanelSegments
import ing.fuyaoskyrocket.keyboard.input.bar.ui.CandidateDrag
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.decoration.FlexboxHorizontalDecoration
import ing.fuyaoskyrocket.keyboard.input.panelLabel
import ing.fuyaoskyrocket.keyboard.utils.alpha
import kotlin.math.roundToInt
import splitties.dimensions.dp

internal class ExpandedCandidateLayout(
    context: Context, theme: Theme, titleInsetPx: Int, choose: (CandidateFilter) -> Unit,
    stroke: (String) -> Unit, erase: () -> Unit, more: () -> Unit
) : FrameLayout(context) {
    val tabs = PanelSegments(context, theme, CandidateFilter.entries.map { context.getString(it.label) }) {
        choose(CandidateFilter.entries[it])
    }
    val recyclerView = RecyclerView(context).apply {
        keyboardScrollEdge(titleInsetPx, fitToRows = true)
        itemAnimator = null
        addItemDecoration(FlexboxHorizontalDecoration(ShapeDrawable(RectShape()).apply {
            intrinsicHeight = maxOf(1, dp(.5f).roundToInt())
            paint.color = theme.dividerColor.alpha(.22f)
        }))
    }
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

    init {
        id = R.id.expanded_candidate_view
        isClickable = true
        addView(recyclerView)
        addView(empty, LayoutParams(LayoutParams.MATCH_PARENT, dp(32), Gravity.CENTER))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // A tap between controls must never select a candidate behind the footer.
            isClickable = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(next, LayoutParams.MATCH_PARENT, dp(38))
            addView(strokeBar, LayoutParams.MATCH_PARENT, dp(42))
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val footer = (if (next.isVisible) next.layoutParams.height else 0) +
            (if (strokeBar.isVisible) strokeBar.layoutParams.height else 0)
        if (recyclerView.paddingBottom != footer) {
            recyclerView.setPadding(0, recyclerView.paddingTop, 0, footer)
        }
        empty.translationY = (recyclerView.paddingTop - footer) / 2f
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun updateFilter(mode: CandidateFilter, prefix: String) {
        tabs.select(mode.ordinal)
        strokeBar.isVisible = mode != CandidateFilter.Emoji
        prefixLabel.text = if (prefix.isEmpty()) context.getString(R.string.first_stroke)
            else (if (prefix.length > 6) "…" else "") + prefix.takeLast(6)
        clearIcon.isVisible = prefix.isNotEmpty()
        prefixButton.isEnabled = prefix.isNotEmpty()
        prefixButton.contentDescription = if (prefix.isEmpty()) null else "$prefix, " + context.getString(R.string.clear)
    }

    private val showContinuation = Runnable {
        if (isAttachedToWindow && !recyclerView.canScrollVertically(1) && !recyclerView.canScrollVertically(-1)) {
            next.isVisible = true
        }
    }

    fun status(noResults: Boolean, loading: Boolean, canLoad: Boolean, failed: Boolean = false) {
        empty.isVisible = noResults && !failed
        empty.setText(if (loading) R.string.loading else R.string.filter_empty)
        // Scrollable results prefetch at the end. Sparse filters need a manual
        // continuation even if no cells in the current batch match.
        recyclerView.removeCallbacks(showContinuation)
        next.isVisible = failed
        if (!loading && !failed && canLoad) recyclerView.post(showContinuation)
        next.setText(if (failed) R.string.rime_retry else R.string.filter_more)
    }

    var drag: CandidateDrag? = null
    private var fromTop = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            // Reserve the first row for closing at the top. Other rows can always scroll.
            val top = recyclerView.paddingTop
            val bottom = recyclerView.bottom - recyclerView.paddingBottom
            fromTop = event.y >= top && event.y < bottom && !recyclerView.canScrollVertically(-1) &&
                (event.y <= (recyclerView.getChildAt(0)?.bottom ?: top + dp(42)) || !recyclerView.canScrollVertically(1))
        }
        return if (fromTop) drag?.dispatch(event) { super.dispatchTouchEvent(it) }
            ?: super.dispatchTouchEvent(event) else super.dispatchTouchEvent(event)
    }
}
