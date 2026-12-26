/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.picker

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.StateListDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.candidates.CandidateItemUi
import ing.fuyaoskyrocket.keyboard.input.candidates.candidateStyle
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.applyStripWidth
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.styleStrip
import ing.fuyaoskyrocket.keyboard.input.keyboard.insetRadiusDrawable
import ing.fuyaoskyrocket.keyboard.input.panelLabel
import ing.fuyaoskyrocket.keyboard.utils.alpha
import ing.fuyaoskyrocket.keyboard.utils.pressHighlightDrawable
import ing.fuyaoskyrocket.keyboard.utils.rippleDrawable
import splitties.dimensions.dp

/** The category strip shares candidate scrolling and selection styling, without Rime indices. */
internal class PickerTabsUi(
    private val ctx: Context, private val theme: Theme, private val symbols: Boolean
) {
    private val style = AppPrefs.getInstance().keyboard.candidateStyle().let {
        it.copy(indexSize = 0, font = minOf(it.font, 15), side = minOf(it.side, 6))
    }
    private val manager = LinearLayoutManager(ctx, RecyclerView.HORIZONTAL, false)
    val root = object : RecyclerView(ctx) {
        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN && scrollState == SCROLL_STATE_SETTLING) stopScroll()
            return super.onInterceptTouchEvent(event)
        }
    }.apply {
        layoutManager = manager
        styleStrip()
        setPaddingRelative(dp(8), 0, 0, 0)
    }
    private var selected = RecyclerView.NO_POSITION
    private var categories = emptyList<PickerData.Category>()
    private var marks = emptyList<String>()
    private var choose: (Int) -> Unit = {}
    private var columnWidth = ctx.dp(88)

    // The grid and the strip share category order, selection and click handling.
    val overview = if (symbols) object : RecyclerView(ctx) {
        private val grid = GridLayoutManager(ctx, 1)
        init {
            keyboardScrollEdge()
            layoutManager = grid
            itemAnimator = null
            visibility = GONE
        }

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val columns = (MeasureSpec.getSize(widthSpec) / columnWidth).coerceAtLeast(1)
            grid.spanCount = columns
            super.onMeasure(widthSpec, heightSpec)
        }
    } else null

    fun setTabs(categories: List<PickerData.Category>, data: PickerGrid, onClick: (Int) -> Unit) {
        this.categories = categories
        if (symbols) marks = categories.mapIndexed { index, category ->
            if (index == 0) "" else symbolMark(category.title, data.representative(index).orEmpty())
        }
        choose = onClick
        selected = RecyclerView.NO_POSITION
        root.adapter = Tabs()
        overview?.let {
            // Keep long translations readable while retaining several columns for shorter titles.
            val paint = ctx.panelLabel(theme, "", style.font.toFloat()).paint
            val widest = categories.maxOf { category -> paint.measureText(ctx.getString(category.title)) }
            columnWidth = (widest.toInt() + ctx.dp(2 * style.side + 4)).coerceIn(ctx.dp(88), ctx.dp(156))
            it.adapter = Tabs(expanded = true)
        }
    }

    fun activateTab(index: Int) {
        if (index == selected || index !in categories.indices) return
        val previous = selected
        selected = index
        // Do not rebind or invalidate adjacent click targets while the strip is moving.
        for (list in listOfNotNull(root, overview)) {
            if (previous >= 0) list.findViewHolderForAdapterPosition(previous)?.itemView?.selectTab(false)
            list.findViewHolderForAdapterPosition(index)?.itemView?.selectTab(true)
        }
        root.post {
            if (selected != index || root.scrollState == RecyclerView.SCROLL_STATE_DRAGGING) return@post
            val tab = manager.findViewByPosition(index)
            if (tab == null || tab.left < root.paddingLeft || tab.right > root.width - root.paddingRight) {
                root.scrollToPosition(index)
            }
        }
    }

    fun showOverview() {
        overview?.visibility = View.VISIBLE
        if (selected >= 0) overview?.scrollToPosition(selected)
    }

    private fun View.selectTab(active: Boolean) {
        isActivated = active
        isSelected = active
    }

    private class Holder(view: View, val label: CandidateItemUi? = null) : RecyclerView.ViewHolder(view)

    private inner class Tabs(private val expanded: Boolean = false) : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = categories.size
        override fun getItemViewType(position: Int) = if (expanded || symbols && position > 0 || categories[position].icon == 0) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val holder = if (viewType == 1) Holder(icon()) else {
                val label = CandidateItemUi(ctx, theme,
                    if (symbols && !expanded) style.copy(font = 19) else style)
                Holder(label.root, label)
            }
            holder.itemView.apply {
                isFocusable = true
                layoutParams = if (expanded) RecyclerView.LayoutParams(MATCH_PARENT, dp(44))
                    else RecyclerView.LayoutParams(WRAP_CONTENT, MATCH_PARENT)
                onPickerClick {
                    val index = holder.bindingAdapterPosition
                    if (index != RecyclerView.NO_POSITION) choose(index)
                }
            }
            return holder
        }

        override fun onViewAttachedToWindow(holder: Holder) {
            holder.itemView.selectTab(holder.bindingAdapterPosition == selected)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val category = categories[position]
            val title = ctx.getString(category.title)
            val view = holder.itemView
            if (view is ImageView) {
                view.contentDescription = title
                view.tooltipText = title
                view.setImageResource(category.icon)
            } else {
                val label = if (symbols && !expanded) marks[position] else title
                holder.label?.bindLabel(label, title)
                view.tooltipText = if (label != title) title else null
            }
            view.selectTab(position == selected)
            if (!expanded) view.applyStripWidth(root.width - root.paddingStart, itemCount)
        }
    }

    private fun icon() = ImageView(ctx).apply {
        imageTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(theme.keyTextColor, theme.keyTextColor.alpha(.72f))
        )
        scaleType = ImageView.ScaleType.FIT_CENTER
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_selected),
                insetRadiusDrawable(ctx.dp(6), ctx.dp(6), Float.MAX_VALUE, theme.keyTextColor.alpha(.12f)))
        }
        setPadding(dp(10), 0, dp(10), 0)
        foreground = if (KeyboardMotion.shouldAnimate()) rippleDrawable(theme.keyPressHighlightColor)
            else pressHighlightDrawable(theme.keyPressHighlightColor)
    }
}
