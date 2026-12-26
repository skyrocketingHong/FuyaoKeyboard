/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.candidates.expanded

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import ing.fuyaoskyrocket.keyboard.input.rowScrollDistance
import ing.fuyaoskyrocket.keyboard.input.PanelSegments
import ing.fuyaoskyrocket.keyboard.input.bar.ui.CandidateDrag
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.decoration.FlexboxHorizontalDecoration
import ing.fuyaoskyrocket.keyboard.input.panelLabel
import ing.fuyaoskyrocket.keyboard.utils.alpha
import kotlin.math.roundToInt
import splitties.dimensions.dp

internal fun canDockStrokes(width: Int, height: Int, minimum: Int): Boolean =
    height >= minimum && width >= (STROKES.length + 2) * minimum

internal class ExpandedCandidateLayout(
    context: Context, theme: Theme, private var titleInsetPx: Int, choose: (CandidateFilter) -> Unit,
    stroke: (String) -> Unit, erase: () -> Unit, more: () -> Unit
) : FrameLayout(context) {
    val tabs = PanelSegments(context, theme, CandidateFilter.entries.map { context.getString(it.label) }) {
        choose(CandidateFilter.entries[it])
    }
    val recyclerView: RecyclerView = object : RecyclerView(context) {
        override fun canScrollVertically(direction: Int) = rowScrollDistance(direction < 0) > 0

        override fun draw(canvas: Canvas) {
            // RecyclerView draws item decorations outside dispatchDraw's padding clip.
            if (!clipToPadding) return super.draw(canvas)
            val saved = canvas.save()
            canvas.clipRect(0, paddingTop, width, height - paddingBottom)
            super.draw(canvas)
            canvas.restoreToCount(saved)
        }
    }.apply {
        keyboardScrollEdge(titleInsetPx, fitToRows = true)
        itemAnimator = null
        // The list extends beyond the touch surface. Stretching that oversized
        // layer makes the visible rows jump when the scroll direction reverses.
        overScrollMode = OVER_SCROLL_NEVER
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

    private var slot: FrameLayout? = null
    private var showStrokes = true
    private val docked get() = strokeBar.parent !== controls
    private val moveStrokes = Runnable { placeStrokes() }
    private val slotLayout = OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> schedulePlacement() }
    private val slotAttachment = object : OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = schedulePlacement()
        override fun onViewDetachedFromWindow(v: View) = schedulePlacement()
    }

    // A vendor slot may disappear or move to another parent during layout.
    // Move the same controls only after that traversal has finished.
    private fun schedulePlacement() {
        removeCallbacks(moveStrokes)
        post(moveStrokes)
    }

    fun bindDock(target: FrameLayout?) {
        if (slot === target) return
        removeCallbacks(moveStrokes)
        slot?.removeOnLayoutChangeListener(slotLayout)
        slot?.removeOnAttachStateChangeListener(slotAttachment)
        slot = target
        target?.addOnLayoutChangeListener(slotLayout)
        target?.addOnAttachStateChangeListener(slotAttachment)
        placeStrokes()
    }

    private fun placeStrokes() {
        val minimum = dp(32)
        val target = slot?.takeIf { it.isAttachedToWindow && canDockStrokes(it.width, it.height, minimum) }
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

    fun reveal(progress: Float) {
        extensions.alpha = progress
        updateStrokes()
    }

    private fun updateStrokes() {
        // The dock is outside the reveal clip. Do not leave live keys in it
        // during a cancelled drag, in Emoji mode or after the panel closes.
        strokeBar.isVisible = showStrokes && (!docked || extensions.alpha == 1f)
    }

    init {
        id = R.id.expanded_candidate_view
        isClickable = true
        addView(recyclerView)
        addView(empty, LayoutParams(LayoutParams.MATCH_PARENT, dp(32), Gravity.CENTER))
        addView(controls, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    }

    // The IME handles the preedit and vendor strip outside this view's touch bounds.
    // Only the scrolling child extends into them. The preview owns the entire area.
    private var above = 0
    private var below = 0
    private var dock = 0

    fun previewInsets(title: Int, localDock: Int) {
        titleInsetPx = title
        setInsets(0, localDock, 0)
    }

    fun setInsets(preedit: Int, localDock: Int, vendor: Int) {
        if (above == preedit && dock == localDock && below == vendor) return
        above = preedit
        dock = localDock
        below = vendor
        requestLayout()
    }

    // Replay only the native filtered child into the same IME panel's uncovered
    // strips. No editor capture, bitmap, second list or duplicate hit targets.
    val extensions = object : View(context) {
        override fun onDraw(canvas: Canvas) = drawExtensions(canvas, width)
    }

    private fun drawExtensions(canvas: Canvas, canvasWidth: Int) {
        if (!canvas.isHardwareAccelerated || !isShown ||
            (above == 0 && below == 0) || width == 0 || height == 0) return
        val saved = canvas.save()
        canvas.translate(((canvasWidth - width) / 2).toFloat(), above.toFloat())
        canvas.clipRect(0, -above, width, height + below)
        canvas.clipOutRect(0, 0, width, height)
        drawChild(canvas, recyclerView, drawingTime)
        canvas.restoreToCount(saved)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val footer = (if (next.isVisible) next.layoutParams.height else 0) +
            (if (!docked && strokeBar.isVisible) strokeBar.layoutParams.height else 0)
        val adapter = recyclerView.adapter as? ExpandedCandidatesAdapter
        // One more row on each side keeps the blur kernel supplied during a fling.
        val extra = dp(adapter?.rowHeightDp ?: 42)
        val start = above + extra
        val end = below + extra
        val top = start + titleInsetPx
        val bottom = end + dock + footer
        (controls.layoutParams as LayoutParams).bottomMargin = dock
        (recyclerView.layoutParams as LayoutParams).apply {
            topMargin = -start
            bottomMargin = -end
        }
        recyclerView.setPadding(0, top, 0, bottom)
        adapter?.updateInsets(top, bottom)
        empty.translationY = (titleInsetPx - footer - dock) / 2f
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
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

    val atTop get() = !recyclerView.canScrollVertically(-1)

    var drag: CandidateDrag? = null
    private var fromTop = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            // Reserve the first row for closing at the top. Other rows can always scroll.
            val top = recyclerView.top + recyclerView.paddingTop
            val bottom = recyclerView.bottom - recyclerView.paddingBottom
            val first = (recyclerView.adapter as? ExpandedCandidatesAdapter)?.firstWordPosition ?: 0
            val row = recyclerView.layoutManager?.findViewByPosition(first)
            val firstBottom = row?.let { it.bottom + recyclerView.top } ?: top
            fromTop = event.y >= top && event.y < bottom && atTop &&
                (event.y <= firstBottom || !recyclerView.canScrollVertically(1))
        }
        return if (fromTop) drag?.dispatch(event) { super.dispatchTouchEvent(it) }
            ?: super.dispatchTouchEvent(event) else super.dispatchTouchEvent(event)
    }
}
