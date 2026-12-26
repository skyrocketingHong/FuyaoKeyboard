/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.clipboard

import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import ing.fuyaoskyrocket.keyboard.data.clipboard.db.ClipboardEntry
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import kotlin.math.min

internal class ClipboardAdapter(
    private val theme: Theme,
    private val maskSensitive: Boolean,
    private val paste: (ClipboardEntry) -> Unit,
    private val togglePin: (ClipboardEntry) -> Unit,
    private val menu: (View, ClipboardEntry) -> Unit
) : PagingDataAdapter<ClipboardEntry, TextCardHolder>(diffCallback) {
    companion object {
        private val diffCallback = object : DiffUtil.ItemCallback<ClipboardEntry>() {
            override fun areItemsTheSame(
                oldItem: ClipboardEntry,
                newItem: ClipboardEntry
            ): Boolean {
                return oldItem.id == newItem.id
            }

            override fun areContentsTheSame(
                oldItem: ClipboardEntry,
                newItem: ClipboardEntry
            ): Boolean {
                return oldItem == newItem
            }
        }

        /**
         * excerpt text to show on the keyboard, to reduce render time of very long text
         * @param str text to excerpt
         * @param mask mask text content with "•"
         * @param lines max output lines
         * @param chars max chars per output line
         */
        fun excerptText(
            str: String,
            mask: Boolean = false,
            lines: Int = 4,
            chars: Int = 128
        ): String = buildString {
            val length = str.length
            var lineBreak = -1
            for (i in 1..lines) {
                val start = lineBreak + 1   // skip previous '\n'
                val excerptEnd = min(start + chars, length)
                lineBreak = str.indexOf('\n', start)
                if (lineBreak < 0) {
                    // no line breaks remaining, substring to end of text
                    if (mask) {
                        append(ClipboardEntry.BULLET.repeat(excerptEnd - start))
                    } else {
                        append(str.substring(start, excerptEnd))
                    }
                    break
                } else {
                    val end = min(excerptEnd, lineBreak)
                    // append one line exactly
                    if (mask) {
                        append(ClipboardEntry.BULLET.repeat(end - start))
                    } else {
                        appendLine(str.substring(start, end))
                    }
                }
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = TextCardHolder(parent)

    override fun onBindViewHolder(holder: TextCardHolder, position: Int) {
        val entry = getItem(position) ?: return holder.clear()
        fun current(action: (ClipboardEntry) -> Unit) {
            val index = holder.bindingAdapterPosition
            if (index != RecyclerView.NO_POSITION && peek(index) == entry) action(entry)
        }
        holder.bind(
            entry.id, excerptText(entry.text, entry.sensitive && maskSensitive), theme,
            paste = { current(paste) }, longPress = { current { menu(holder.itemView, it) } },
            pinned = entry.pinned, togglePin = { current(togglePin) }
        )
    }

    override fun onViewRecycled(holder: TextCardHolder) = holder.clear()
}
