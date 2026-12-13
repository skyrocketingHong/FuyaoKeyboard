/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.picker

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.keyboard.NumberKeyboard
import ing.fuyaoskyrocket.keyboard.input.keyboard.TextKeyboard
import ing.fuyaoskyrocket.keyboard.input.panelLabel
import ing.fuyaoskyrocket.keyboard.utils.alpha
import kotlin.math.abs
import splitties.dimensions.dp

/** Give FuyaoKey vertical flicks exclusive ownership before horizontal slop is crossed. */
internal class PickerRecycler(context: Context) : RecyclerView(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var axis = 0

    init {
        layoutDirection = LAYOUT_DIRECTION_LTR
        itemAnimator = null
        isFocusable = false
        setHasFixedSize(true)
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = e.x
                startY = e.y
                axis = 0
            }
            MotionEvent.ACTION_MOVE -> if (axis == 0) {
                val dx = abs(e.x - startX)
                val dy = abs(e.y - startY)
                if (maxOf(dx, dy) > slop) axis = if (dy > dx) 1 else 2
            }
        }
        if (axis == 1 && e.actionMasked == MotionEvent.ACTION_MOVE) return false
        return super.onInterceptTouchEvent(e)
    }
}

private class GridProgress(context: Context, theme: Theme) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.keyTextColor.alpha(.36f) }
    private var fraction = 0f
    private var extent = 0f

    fun update(offset: Float, range: Float, visible: Int) {
        extent = if (range > visible) visible / range else 0f
        fraction = (offset / (range - visible).coerceAtLeast(1f)).coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (extent <= 0f) return
        val length = maxOf(width * extent, dp(24f)).coerceAtMost(width.toFloat())
        val x = (width - length) * fraction
        canvas.drawRoundRect(x, 0f, x + length, height.toFloat(), height.toFloat(), height.toFloat(), paint)
    }
}

internal class PickerLayout(
    context: Context, theme: Theme, private val key: PickerWindow.Key, private val rows: Int,
    cells: PickerCells, switch: (String) -> Unit, erase: () -> Unit
) : LinearLayout(context) {
    private val manager = GridLayoutManager(context, rows, RecyclerView.HORIZONTAL, false)
    private val tabs = PickerTabsUi(context, theme)
    private val progress = GridProgress(context, theme)
    private val recentEmpty = context.panelLabel(theme, context.getString(R.string.picker_recent_empty))
    private val letters = context.panelLabel(theme, "ABC", 15f).apply {
        setOnClickListener { switch(TextKeyboard.Name) }
    }
    private val list = PickerRecycler(context).apply {
        layoutManager = manager
        adapter = cells
    }
    private val content = LinearLayout(context).apply { orientation = VERTICAL }
    private var grid: PickerGrid? = null
    private var categories = emptyList<PickerData.Category>()
    private var recentEmptyTab = false
    private val backspace = ToolButton(context, R.drawable.ic_baseline_backspace_24, theme).apply {
        contentDescription = context.getString(R.string.backspace)
        repeatEnabled = true
        onRepeatListener = { erase() }
        setOnClickListener { erase() }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) backspace.cancelGestures()
    }

    init {
        orientation = VERTICAL
        addView(content, LayoutParams(-1, -1))
        content.addView(FrameLayout(context).apply {
            addView(list)
            addView(recentEmpty)
            recentEmpty.isVisible = false
        }, LayoutParams(-1, 0, 1f))
        content.addView(progress, LayoutParams(-1, dp(3)).apply { setMargins(dp(8), 0, dp(8), dp(2)) })
        val controls = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(letters, dp(54), -1)
            if (key == PickerWindow.Key.Symbol) addView(context.panelLabel(theme, "123", 15f).apply {
                contentDescription = context.getString(R.string.picker_number_pad)
                setOnClickListener { switch(NumberKeyboard.Name) }
            }, dp(44), -1)
            addView(tabs.root, LayoutParams(0, -1, 1f))
            addView(backspace, dp(48), -1)
        }
        content.addView(controls, -1, dp(44))
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = sync()
        })
        list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> sync() }
    }

    fun setAscii(ascii: Boolean) {
        letters.text = when {
            ascii -> "ABC"
            key == PickerWindow.Key.Emoji -> context.getString(R.string.picker_pinyin)
            else -> context.getString(R.string.picker_return)
        }
        letters.contentDescription = context.getString(R.string.back_to_keyboard)
    }

    fun search(panel: View?) {
        list.stopScroll()
        if (childCount > 1) removeViewAt(1)
        content.isVisible = panel == null
        if (panel != null) addView(panel, -1, -1)
    }

    fun display(data: PickerGrid, categories: List<PickerData.Category>, recent: Int) {
        val old = grid
        val first = manager.findFirstVisibleItemPosition().coerceAtLeast(0)
        val category = old?.category(first) ?: 1.coerceAtMost(categories.lastIndex)
        val offset = if (old == null) 0 else first - old.starts[category]
        val left = manager.findViewByPosition(first)?.left ?: 0
        grid = data
        (list.adapter as PickerCells).submit(data.cells, recent)
        recentEmptyTab = recent == 0
        if (categories != this.categories) {
            this.categories = categories
            tabs.setTabs(categories) { index ->
                list.stopScroll()
                val empty = index == 0 && recentEmptyTab
                recentEmpty.isVisible = empty
                list.visibility = if (empty) INVISIBLE else VISIBLE
                progress.visibility = list.visibility
                if (!empty) grid?.let { manager.scrollToPositionWithOffset(it.position(index), 0) }
                tabs.activateTab(index)
            }
        }
        recentEmpty.isVisible = data.cells.isEmpty()
        list.isVisible = !recentEmpty.isVisible
        progress.visibility = list.visibility
        val target = category.coerceIn(0, categories.lastIndex)
        manager.scrollToPositionWithOffset(data.position(target, offset), left)
        tabs.activateTab(target)
    }

    private fun sync() {
        val data = grid ?: return
        if (!list.isVisible) return
        val first = manager.findFirstVisibleItemPosition()
        val cell = manager.findViewByPosition(first) ?: return
        val columns = (data.cells.size + rows - 1) / rows
        val offset = first / rows * cell.width - cell.left
        val atEnd = !list.canScrollHorizontally(1) && list.canScrollHorizontally(-1)
        tabs.activateTab(data.category(if (atEnd) data.cells.lastIndex else first))
        progress.update(offset.toFloat(), columns * cell.width.toFloat(), list.width)
    }
}
