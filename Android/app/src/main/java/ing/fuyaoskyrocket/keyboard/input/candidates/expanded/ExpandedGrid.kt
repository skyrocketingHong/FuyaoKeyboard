/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.candidates.expanded

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.PanelSegments
import ing.fuyaoskyrocket.keyboard.input.bar.ui.PanelDrag
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.decoration.FlexboxHorizontalDecoration
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import ing.fuyaoskyrocket.keyboard.input.rowScrollDistance
import ing.fuyaoskyrocket.keyboard.utils.alpha
import kotlin.math.roundToInt
import splitties.dimensions.dp

/** Keep the full list scrollable if the first row fills most of a short viewport. */
internal fun canCloseGridFromBody(y: Float, top: Int, bottom: Int, firstBottom: Int, scrollable: Boolean): Boolean {
    if (y < top || y >= bottom) return false
    return !scrollable || (firstBottom - top <= (bottom - top) / 2 && y < firstBottom)
}

/** Candidates and keyboard settings share one scrolling surface, header and drag boundary. */
@SuppressLint("ViewConstructor") // Programmatic IME views require the active layout and theme.
internal open class ExpandedGrid(
    context: Context, theme: Theme, protected var titleInsetPx: Int, val tabs: PanelSegments,
    private val rowHeight: Int
) : FrameLayout(context) {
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

    init {
        isClickable = true
        addView(recyclerView)
    }

    protected open val firstItem get() = 0
    protected open val footerHeight get() = 0
    protected open val rowHeightDp get() = rowHeight
    protected open fun onListInsets(top: Int, bottom: Int) {}

    open fun reveal(progress: Float) {
        extensions.alpha = progress
    }

    // The host supplies the full bottom viewport. Only the integrated preedit
    // still needs a separate upper strip. The preview owns the entire area.
    private var above = 0
    protected var dock = 0
        private set

    fun previewInsets(title: Int, localDock: Int) {
        titleInsetPx = title
        setInsets(0, localDock)
    }

    fun setInsets(preedit: Int, localDock: Int) {
        if (above == preedit && dock == localDock) return
        above = preedit
        dock = localDock
        requestLayout()
    }

    // Replay the filtered child under the preedit. No editor capture, bitmap,
    // second list or duplicate hit targets.
    val extensions = object : View(context) {
        override fun onDraw(canvas: Canvas) = drawExtensions(canvas, width)
    }

    private fun drawExtensions(canvas: Canvas, canvasWidth: Int) {
        if (!canvas.isHardwareAccelerated || !isShown ||
            above == 0 || width == 0 || height == 0) return
        val saved = canvas.save()
        canvas.translate(((canvasWidth - width) / 2).toFloat(), above.toFloat())
        canvas.clipRect(0, -above, width, 0)
        drawChild(canvas, recyclerView, drawingTime)
        canvas.restoreToCount(saved)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // One more row on each side keeps the blur kernel supplied during a fling.
        val extra = dp(rowHeightDp)
        val start = above + extra
        val end = extra
        val top = start + titleInsetPx
        val bottom = end + dock + footerHeight
        (recyclerView.layoutParams as LayoutParams).apply {
            topMargin = -start
            bottomMargin = -end
        }
        recyclerView.setPadding(0, top, 0, bottom)
        onListInsets(top, bottom)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    val atTop get() = !recyclerView.canScrollVertically(-1)

    var drag: PanelDrag? = null
    private var fromTop = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            // Reserve the first row for closing at the top. Other rows can always scroll.
            val top = recyclerView.top + recyclerView.paddingTop
            val bottom = recyclerView.bottom - recyclerView.paddingBottom
            val row = recyclerView.layoutManager?.findViewByPosition(firstItem)
            val firstBottom = row?.let { it.bottom + recyclerView.top } ?: top
            fromTop = atTop && canCloseGridFromBody(event.y, top, bottom, firstBottom, recyclerView.canScrollVertically(1))
        }
        return if (fromTop) drag?.dispatch(event) { super.dispatchTouchEvent(it) }
            ?: super.dispatchTouchEvent(event) else super.dispatchTouchEvent(event)
    }
}
