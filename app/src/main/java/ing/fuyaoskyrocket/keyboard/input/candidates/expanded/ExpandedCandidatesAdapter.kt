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

    @SuppressLint("NotifyDataSetChanged")
    fun submit(groups: List<CandidateGroup>) {
        if (mode.grouped) {
            rows = groups.flatMap { group ->
                val lines = group.words.chunked(columns)
                lines.mapIndexed { i, cells ->
                    GroupRow(if (i == 0) group.heading.orEmpty() else "", cells, i == lines.lastIndex)
                }
            }
        } else words = groups.firstOrNull()?.words.orEmpty()
        notifyDataSetChanged()
    }

    fun manager(context: Context): RecyclerView.LayoutManager = when {
        mode.grouped -> LinearLayoutManager(context)
        flow -> FlexboxLayoutManager(context).apply { alignItems = AlignItems.FLEX_START }
        else -> GridLayoutManager(context, columns).apply {
            val paint = context.panelLabel(theme, "", style.font.toFloat()).paint
            val numberPaint = context.panelLabel(theme, "", style.indexSize.toFloat()).apply {
                fontFeatureSettings = "tnum"
            }.paint
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int {
                    if (mode != CandidateFilter.All) return 1
                    val word = words[position]
                    val number = if (style.indexSize == 0) 0f else
                        numberPaint.measureText(style.format.format(word.index)) + context.dp(style.gap)
                    val desired = candidateWidth(paint.measureText(word.value.textWithComment()), number,
                        context.dp(style.side), context.dp(CANDIDATE_GUTTER_DP))
                    return ceil(desired * columns / width.coerceAtLeast(1)).toInt().coerceIn(1, columns)
                }
            }
        }
    }

    class Holder(view: View, val cells: List<CandidateItemUi>,
                 val header: android.widget.TextView? = null) : RecyclerView.ViewHolder(view)

    override fun getItemCount() = if (mode.grouped) rows.size else words.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val ctx = parent.context
        val height = ctx.dp(if (mode == CandidateFilter.Emoji) maxOf(50, style.rowHeight) else style.rowHeight)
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
        val group = rows.getOrNull(position)
        holder.header?.text = group?.header
        holder.itemView.tag = group?.last
        holder.cells.forEachIndexed { column, cell ->
            val word = if (group == null) words[position] else group.cells.getOrNull(column)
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
