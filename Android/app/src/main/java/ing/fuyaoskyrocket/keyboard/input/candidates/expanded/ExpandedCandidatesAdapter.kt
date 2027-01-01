// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.candidates.expanded

import ing.fuyaoskyrocket.keyboard.input.candidates.candidateWidth
import ing.fuyaoskyrocket.keyboard.input.candidates.CANDIDATE_GUTTER_DP

import ing.fuyaoskyrocket.keyboard.input.candidates.CandidateStyle
import ing.fuyaoskyrocket.keyboard.input.candidates.candidateStyle

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.Space
import android.widget.LinearLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.flexbox.AlignItems
import com.google.android.flexbox.FlexboxLayoutManager
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.candidates.CandidateItemUi
import ing.fuyaoskyrocket.keyboard.input.panelLabel
import ing.fuyaoskyrocket.keyboard.utils.alpha
import kotlin.math.ceil
import splitties.dimensions.dp

/**
 * GridLayoutManager asks for the starting column when filling backwards.
 * Its default lookup walks the entire prefix. Keep the geometry of measured
 * words across page appends so reversing the scroll never remeasures them.
 */
internal class CandidateGridSpans(private val columns: Int, private val measure: (Int, Int) -> Int) {
    data class Slot(val row: Int, val column: Int, val span: Int)

    private val slots = ArrayList<Slot>()
    private var width = 0

    fun clear() = slots.clear()

    fun lookup(manager: GridLayoutManager) = object : GridLayoutManager.SpanSizeLookup() {
        override fun getSpanSize(position: Int) = slot(position, manager.width).span
        override fun getSpanIndex(position: Int, spanCount: Int) = slot(position, manager.width).column
        override fun getSpanGroupIndex(position: Int, spanCount: Int) = slot(position, manager.width).row
    }

    fun slot(position: Int, available: Int): Slot {
        if (width != available) {
            width = available
            clear()
        }
        while (slots.size <= position) {
            val span = measure(slots.size, width).coerceIn(1, columns)
            val previous = slots.lastOrNull()
            val row = previous?.row ?: 0
            val next = if (previous == null) 0 else previous.column + previous.span
            slots.add(if (next + span > columns) Slot(row + 1, 0, span) else Slot(row, next, span))
        }
        return slots[position]
    }
}

/** Virtualize each wrapped group row. An entire common radical may occupy many screens. */
internal class ExpandedCandidatesAdapter(
    private val theme: Theme, private val mode: CandidateFilter, private val flow: Boolean,
    private val columns: Int, private val onSelect: (IndexedWord) -> Unit,
    private val onMenu: (IndexedWord, View) -> Unit,
    appearance: CandidateStyle = AppPrefs.getInstance().keyboard.candidateStyle()
) : RecyclerView.Adapter<ExpandedCandidatesAdapter.Holder>() {
    private val style = if (mode == CandidateFilter.Emoji) appearance.copy(font = 27) else appearance
    private data class GroupRow(val header: String, val cells: List<IndexedWord>, val last: Boolean)
    private var rows = emptyList<GroupRow>()
    private var words = emptyList<IndexedWord>()
    private var spans: CandidateGridSpans? = null

    val rowHeightDp get() = if (mode == CandidateFilter.Emoji) maxOf(50, style.rowHeight) else style.rowHeight
    val contentCount get() = if (mode.grouped) rows.size else words.size
    val firstWordPosition get() = if (flow) 1 else 0

    @SuppressLint("NotifyDataSetChanged")
    fun submit(groups: List<CandidateGroup>, list: RecyclerView? = null) {
        if (mode.grouped) {
            val layout = list?.layoutManager as? LinearLayoutManager
            val first = layout?.findFirstVisibleItemPosition() ?: RecyclerView.NO_POSITION
            val anchor = rows.getOrNull(first)?.cells?.firstOrNull()
            val offset = layout?.findViewByPosition(first)?.let { layout.getDecoratedTop(it) - layout.paddingTop }
            rows = groups.flatMap { group ->
                val lines = group.words.chunked(columns)
                lines.mapIndexed { i, cells ->
                    GroupRow(if (i == 0) group.heading.orEmpty() else "", cells, i == lines.lastIndex)
                }
            }
            notifyDataSetChanged()
            // A larger radical can move ahead of the current one as a page arrives.
            if (anchor != null && offset != null) {
                val position = rows.indexOfFirst { row -> row.cells.any { it === anchor } }
                if (position >= 0) layout.scrollToPositionWithOffset(position, offset)
            }
        } else {
            val old = words
            words = groups.firstOrNull()?.words.orEmpty()
            // The initial snapshot is replaced even if its text matches. Selection
            // handlers must point to the current IndexedWord instances.
            if (old.isNotEmpty() && words.size >= old.size && old.indices.all { old[it] === words[it] }) {
                if (words.size > old.size) notifyItemRangeInserted(firstWordPosition + old.size, words.size - old.size)
            } else {
                spans?.clear()
                notifyDataSetChanged()
            }
        }
    }

    fun manager(context: Context): RecyclerView.LayoutManager = when {
        mode.grouped -> LinearLayoutManager(context)
        // Flexbox stops filling at its padding. Represent the two insets as
        // full-width flex lines, so rows are laid out through both blurred areas.
        flow -> object : FlexboxLayoutManager(context) {
            override fun getPaddingTop() = 0
            override fun getPaddingBottom() = 0
        }.apply { alignItems = AlignItems.FLEX_START }
        else -> GridLayoutManager(context, columns).apply {
            if (mode != CandidateFilter.All) return@apply
            val paint = context.panelLabel(theme, "", style.font.toFloat()).paint
            val numberPaint = context.panelLabel(theme, "", style.indexSize.toFloat()).apply {
                fontFeatureSettings = "tnum"
            }.paint
            val grid = CandidateGridSpans(columns) { position, available ->
                val word = words[position]
                val number = if (style.indexSize == 0) 0f else
                    numberPaint.measureText(style.format.format(word.index)) + context.dp(style.gap)
                val desired = candidateWidth(paint.measureText(word.value.textWithComment()), number,
                    context.dp(style.side), context.dp(CANDIDATE_GUTTER_DP))
                ceil(desired * columns / available.coerceAtLeast(1)).toInt()
            }
            spans = grid
            spanSizeLookup = grid.lookup(this)
        }
    }

    private var before = 0
    private var after = 0

    fun updateInsets(top: Int, bottom: Int) {
        if (!flow || (top == before && bottom == after)) return
        before = top
        after = bottom
        if (itemCount > 0) {
            notifyItemChanged(0)
            notifyItemChanged(itemCount - 1)
        }
    }

    class Holder(view: View, val cells: List<CandidateItemUi>,
                 val header: android.widget.TextView? = null) : RecyclerView.ViewHolder(view)

    override fun getItemCount() = if (flow && words.isNotEmpty()) words.size + 2 else contentCount

    override fun getItemViewType(position: Int) = when {
        !flow -> 0
        position == 0 -> 1
        position == itemCount - 1 -> 2
        else -> 0
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val ctx = parent.context
        if (viewType != 0) {
            val space = Space(ctx).apply {
                tag = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                layoutParams = FlexboxLayoutManager.LayoutParams(-1, 0).apply { flexShrink = 0f }
            }
            return Holder(space, emptyList())
        }
        val height = ctx.dp(rowHeightDp)
        fun cell() = CandidateItemUi(ctx, theme, style, compact = mode != CandidateFilter.All)
        if (!mode.grouped) {
            val ui = cell()
            ui.root.layoutParams = if (flow) FlexboxLayoutManager.LayoutParams(-2, height).apply { flexShrink = 0f }
                else GridLayoutManager.LayoutParams(-1, height)
            return Holder(ui.root, listOf(ui))
        }
        val row = LinearLayout(ctx).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = RecyclerView.LayoutParams(-1, height)
        }
        val header = ctx.panelLabel(theme, "", 18f).apply {
            setBackgroundColor(theme.keyTextColor.alpha(.065f))
            setPadding(0, 0, 0, 0)
        }
        row.addView(header, ctx.dp(46), -1)
        val cells = List(columns) { cell().also { row.addView(it.root, LinearLayout.LayoutParams(0, -1, 1f)) } }
        return Holder(row, cells, header)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        if (holder.itemView is Space) {
            holder.itemView.layoutParams.height = if (position == 0) before else after
            return
        }
        val group = rows.getOrNull(position)
        holder.header?.text = group?.header
        holder.itemView.tag = group?.last
        holder.cells.forEachIndexed { column, cell ->
            val word = if (group == null) words[position - firstWordPosition] else group.cells.getOrNull(column)
            cell.root.cancelGestures()
            cell.root.visibility = if (word == null) View.INVISIBLE else View.VISIBLE
            if (word != null) {
                cell.updateCandidate(word.value, word.index)
                cell.root.setOnClickListener {
                    if (holder.bindingAdapterPosition != RecyclerView.NO_POSITION) onSelect(word)
                }
                cell.root.setOnLongClickListener {
                    if (holder.bindingAdapterPosition != RecyclerView.NO_POSITION) onMenu(word, it)
                    true
                }
            }
        }
    }
}
