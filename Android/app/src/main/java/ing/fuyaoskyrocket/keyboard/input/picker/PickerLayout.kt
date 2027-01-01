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
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.InputFeedbacks
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.keyboard.NumberKeyboard
import ing.fuyaoskyrocket.keyboard.input.keyboard.TextKeyboard
import ing.fuyaoskyrocket.keyboard.input.PanelDockBinding
import ing.fuyaoskyrocket.keyboard.input.panelLabel
import ing.fuyaoskyrocket.keyboard.utils.alpha
import kotlin.math.abs
import splitties.dimensions.dp

internal fun View.onPickerClick(action: () -> Unit) {
    setOnClickListener {
        if (this !is CustomGestureView) InputFeedbacks.hapticFeedback(this)
        action()
    }
}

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

// Keep two complete category targets visible between the return and erase keys.
internal fun canDockPicker(width: Int, height: Int, fixed: Int, tab: Int) =
    height >= tab && width >= fixed + 2 * tab

internal class PickerLayout(
    context: Context, theme: Theme, private val key: PickerWindow.Key, private val rows: Int,
    cells: PickerCells, switch: (String) -> Unit, erase: () -> Unit
) : LinearLayout(context) {
    private val manager = GridLayoutManager(context, rows, RecyclerView.HORIZONTAL, false)
    private val tabs = PickerTabsUi(context, theme, key == PickerWindow.Key.Symbol)
    private val progress = GridProgress(context, theme)
    private val recentEmpty = context.panelLabel(theme, context.getString(R.string.picker_recent_empty))
    private val letters = context.panelLabel(theme, "ABC", 15f).apply {
        onPickerClick { switch(TextKeyboard.Name) }
    }
    private val list = PickerRecycler(context).apply {
        layoutManager = manager
        adapter = cells
    }
    private val gridArea = FrameLayout(context).apply {
        addView(list)
        addView(recentEmpty)
        recentEmpty.isVisible = false
    }
    private var dispatcher: OnBackInvokedDispatcher? = null
    private val back = OnBackInvokedCallback { closeCategories() }
    private val categoriesButton = tabs.overview?.let {
        ToolButton(context, R.drawable.ic_ms_expand_less, theme).apply {
            contentDescription = context.getString(R.string.picker_categories)
            setOnClickListener {
                if (!closeCategories()) {
                    list.stopScroll()
                    gridArea.isVisible = false
                    progress.isVisible = false
                    tabs.showOverview()
                    setDockInset(bottomInset)
                    setIcon(R.drawable.ic_ms_expand_more)
                    contentDescription = context.getString(R.string.picker_hide_categories)
                    dispatcher = findOnBackInvokedDispatcher()
                    dispatcher?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, back)
                }
            }
        }
    }
    private val content = FrameLayout(context)
    private val gridContent = LinearLayout(context).apply { orientation = VERTICAL }
    private var grid: PickerGrid? = null
    private var categories = emptyList<PickerData.Category>()
    private var recentEmptyTab = false
    // A tab jump can leave another category partially visible, especially at either end.
    private var requestedCategory: Int? = null
    private val backspace = ToolButton(context, R.drawable.ic_ms_backspace, theme).apply {
        contentDescription = context.getString(R.string.backspace)
        repeatEnabled = true
        onRepeatListener = { erase() }
        setOnClickListener { erase() }
    }

    private val returnWidth = dp(if (key == PickerWindow.Key.Symbol) 44 else 54)
    private val numbers = categoriesButton?.let {
        context.panelLabel(theme, "123", 15f).apply {
            contentDescription = context.getString(R.string.picker_number_pad)
            onPickerClick { switch(NumberKeyboard.Name) }
        }
    }
    private val controls = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(letters, returnWidth, -1)
        numbers?.let { addView(it, dp(44), -1) }
        addView(tabs.root, LayoutParams(0, -1, 1f))
        categoriesButton?.let { addView(it, dp(44), -1) }
        addView(backspace, dp(48), -1)
    }
    private val symbolHeader = numbers?.let { LinearLayout(context) }
    private val dock = PanelDockBinding(this, { width, height ->
        canDockPicker(width, height, returnWidth + dp(48) + tabs.root.paddingStart, dp(44))
    }, ::place)
    private var bottomInset = 0
    private val docked get() = controls.parent !== content

    fun header(modes: View): View {
        val row = symbolHeader ?: return modes
        row.addView(modes, LayoutParams(0, -1, 1f))
        return row
    }

    fun bindDock(slot: FrameLayout?) = dock.bind(slot)

    private fun place(slot: FrameLayout?) {
        val parent = slot ?: content
        if (controls.parent === parent) return
        backspace.cancelGestures()
        tabs.root.stopScroll()
        if (symbolHeader != null && numbers != null && categoriesButton != null) {
            if (slot != null) {
                controls.removeView(numbers)
                controls.removeView(categoriesButton)
                symbolHeader.addView(numbers, 0, LayoutParams(dp(44), -1))
                symbolHeader.addView(categoriesButton, dp(44), -1)
            } else {
                symbolHeader.removeView(numbers)
                symbolHeader.removeView(categoriesButton)
                controls.addView(numbers, 1, LayoutParams(dp(44), -1))
                controls.addView(categoriesButton, controls.indexOfChild(backspace), LayoutParams(dp(44), -1))
            }
        }
        (controls.parent as android.view.ViewGroup).removeView(controls)
        parent.addView(controls, FrameLayout.LayoutParams(-1, if (slot == null) dp(44) else -1, Gravity.BOTTOM))
        setDockInset(bottomInset)
    }

    fun setDockInset(inset: Int) {
        bottomInset = inset
        // Horizontal grids must keep every row tappable. Only the vertical
        // directory can scroll behind the active dock, with its last row clear.
        val directory = tabs.overview?.isVisible == true
        val localControls = if (docked) 0 else dp(44)
        updatePadding(bottom = if (directory) 0 else inset)
        gridContent.updatePadding(bottom = localControls)
        tabs.overview?.updatePadding(bottom = inset + localControls)
        if (!docked) {
            val params = controls.layoutParams as FrameLayout.LayoutParams
            val margin = if (directory) inset else 0
            if (params.bottomMargin != margin) {
                params.bottomMargin = margin
                controls.layoutParams = params
            }
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) {
            backspace.cancelGestures()
            closeCategories()
        }
    }

    fun closeCategories(): Boolean {
        val overview = tabs.overview ?: return false
        if (!overview.isVisible) return false
        dispatcher?.unregisterOnBackInvokedCallback(back)
        dispatcher = null
        overview.stopScroll()
        overview.isVisible = false
        setDockInset(bottomInset)
        gridArea.isVisible = true
        progress.visibility = list.visibility
        categoriesButton?.apply {
            setIcon(R.drawable.ic_ms_expand_less)
            contentDescription = context.getString(R.string.picker_categories)
        }
        return true
    }

    init {
        orientation = VERTICAL
        addView(content, LayoutParams(-1, -1))
        gridContent.addView(gridArea, LayoutParams(-1, 0, 1f))
        gridContent.addView(progress, LayoutParams(-1, dp(3)).apply { setMargins(dp(8), 0, dp(8), dp(2)) })
        content.addView(gridContent)
        tabs.overview?.let { content.addView(it) }
        content.addView(controls, FrameLayout.LayoutParams(-1, dp(44), Gravity.BOTTOM))
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = sync()
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) requestedCategory = null
            }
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
        backspace.cancelGestures()
        controls.isVisible = panel == null
        content.isVisible = panel == null
        if (panel != null) addView(panel, -1, -1)
    }

    fun display(data: PickerGrid, categories: List<PickerData.Category>, recent: Int) {
        val old = grid
        val first = manager.findFirstVisibleItemPosition().coerceAtLeast(0)
        val category = requestedCategory ?: old?.category(first) ?: 1.coerceAtMost(categories.lastIndex)
        val offset = if (old == null || requestedCategory != null) 0 else first - old.starts[category]
        val left = if (requestedCategory != null) 0 else manager.findViewByPosition(first)?.left ?: 0
        grid = data
        (list.adapter as PickerCells).submit(data.cells, recent)
        recentEmptyTab = recent == 0
        if (categories != this.categories) {
            this.categories = categories
            requestedCategory = null
            tabs.setTabs(categories, data) { index ->
                closeCategories()
                list.stopScroll()
                requestedCategory = index
                val empty = index == 0 && recentEmptyTab
                recentEmpty.isVisible = empty
                list.visibility = if (empty) INVISIBLE else VISIBLE
                progress.visibility = list.visibility
                if (!empty) grid?.let { manager.scrollToPositionWithOffset(it.position(index), 0) }
                tabs.activateTab(index)
            }
        }
        recentEmpty.isVisible = data.cells.isEmpty() || (requestedCategory == 0 && recentEmptyTab)
        list.isVisible = !recentEmpty.isVisible
        progress.isVisible = gridArea.isVisible && list.isVisible
        val target = category.coerceIn(0, categories.lastIndex)
        manager.scrollToPositionWithOffset(data.position(target, offset), left)
        tabs.activateTab(target)
    }

    private fun sync() {
        val data = grid ?: return
        if (!gridArea.isVisible || !list.isVisible) return
        val first = manager.findFirstVisibleItemPosition()
        val cell = manager.findViewByPosition(first) ?: return
        val columns = (data.cells.size + rows - 1) / rows
        val offset = first / rows * cell.width - cell.left
        val atEnd = !list.canScrollHorizontally(1) && list.canScrollHorizontally(-1)
        tabs.activateTab(requestedCategory ?: data.category(if (atEnd) data.cells.lastIndex else first))
        progress.update(offset.toFloat(), columns * cell.width.toFloat(), list.width)
    }
}
