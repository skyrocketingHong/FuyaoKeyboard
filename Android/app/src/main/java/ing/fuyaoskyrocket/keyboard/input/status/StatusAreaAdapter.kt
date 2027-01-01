/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.status

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.CheckBox
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.candidates.CANDIDATE_GUTTER_DP
import ing.fuyaoskyrocket.keyboard.input.candidates.CandidateItemUi
import ing.fuyaoskyrocket.keyboard.input.candidates.CandidateStyle
import ing.fuyaoskyrocket.keyboard.input.candidates.candidateWidth
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.CandidateGridSpans
import ing.fuyaoskyrocket.keyboard.input.panelLabel
import kotlin.math.ceil
import splitties.dimensions.dp

internal class StatusAreaAdapter(
    context: Context, private val theme: Theme, private val style: CandidateStyle, columns: Int
) : RecyclerView.Adapter<StatusAreaAdapter.Holder>() {
    class Holder(val ui: CandidateItemUi) : RecyclerView.ViewHolder(ui.root)

    private val paint = context.panelLabel(theme, "", style.font.toFloat()).paint
    private val spans = CandidateGridSpans(columns) { position, available ->
        val desired = candidateWidth(paint.measureText(entries[position].display), 0f,
            context.dp(style.side), context.dp(CANDIDATE_GUTTER_DP))
        ceil(desired * columns / available.coerceAtLeast(1)).toInt()
    }
    val manager = GridLayoutManager(context, columns).apply { spanSizeLookup = spans.lookup(this) }

    var entries = emptyList<StatusAreaEntry>()
        @SuppressLint("NotifyDataSetChanged")
        set(value) {
            field = value
            spans.clear()
            notifyDataSetChanged()
        }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val cell = CandidateItemUi(parent.context, theme, style)
        cell.root.layoutParams = GridLayoutManager.LayoutParams(-1, parent.dp(style.rowHeight))
        return Holder(cell)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val entry = entries[position]
        val cell = holder.ui
        cell.root.cancelGestures()
        cell.bindLabel(entry.display, entry.label)
        cell.root.isActivated = entry.checked == true
        cell.root.accessibilityDelegate = entry.checked?.let { checked ->
            object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = CheckBox::class.java.name
                    info.isCheckable = true
                    info.setChecked(if (checked) AccessibilityNodeInfo.CHECKED_STATE_TRUE
                        else AccessibilityNodeInfo.CHECKED_STATE_FALSE)
                }
            }
        }
        cell.root.setOnClickListener {
            if (entries.getOrNull(holder.bindingAdapterPosition) === entry) entry.select(it)
        }
    }

    override fun getItemCount() = entries.size
}
