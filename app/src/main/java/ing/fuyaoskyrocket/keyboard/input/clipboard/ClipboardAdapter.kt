/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.clipboard

import android.view.ContextThemeWrapper
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoKeyboardTheme
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.clipboard.db.ClipboardEntry
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import kotlin.math.min

abstract class ClipboardAdapter(
    private val theme: Theme,
    private val entryRadius: Float,
    private val maskSensitive: Boolean
) : PagingDataAdapter<ClipboardEntry, ClipboardAdapter.ViewHolder>(diffCallback) {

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
         * excerpt text to show on ClipboardEntryUi, to reduce render time of very long text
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

    private var popupMenu: ComposeView? = null

    private fun dismissMenu() {
        val menu = popupMenu ?: return
        popupMenu = null
        (menu.parent as? ViewGroup)?.removeView(menu)
        menu.disposeComposition()
    }

    class ViewHolder(val entryUi: ClipboardEntryUi) : RecyclerView.ViewHolder(entryUi.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(ClipboardEntryUi(ContextThemeWrapper(parent.context, R.style.Theme_KeyboardAppTheme), theme, entryRadius))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val entry = getItem(position)
        with(holder.entryUi) {
            if (popupMenu?.parent === root) dismissMenu()
            root.cancelGestures()
            root.isEnabled = entry != null
            pin.isEnabled = entry != null
            pin.setOnClickListener(null)
            if (entry == null) {
                setEntry("", false)
                root.setOnClickListener(null)
                root.setOnLongClickListener(null)
                return
            }
            setEntry(excerptText(entry.text, entry.sensitive && maskSensitive), entry.pinned)
            pin.setOnClickListener { if (entry.pinned) onUnpin(entry.id) else onPin(entry.id) }
            root.setOnClickListener {
                onPaste(entry)
            }
            root.setOnLongClickListener {
                if (!root.isAttachedToWindow || holder.bindingAdapterPosition == RecyclerView.NO_POSITION)
                    return@setOnLongClickListener true
                dismissMenu()
                val anchor = ComposeView(ctx)
                popupMenu = anchor
                root.addView(anchor, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                anchor.setContent {
                    FuyaoKeyboardTheme {
                        ClipboardMenu(entry.pinned, entry.sensitive, { dismissMenu() }) { action ->
                            val index = holder.bindingAdapterPosition
                            if (popupMenu === anchor && index != RecyclerView.NO_POSITION && peek(index) == entry) {
                                dismissMenu()
                                when (action) {
                                    R.string.pin -> onPin(entry.id)
                                    R.string.unpin -> onUnpin(entry.id)
                                    R.string.phrase_add -> if (!entry.sensitive) onAddPhrase(entry.text)
                                    R.string.edit -> onEdit(entry.id)
                                    R.string.share -> onShare(entry)
                                    R.string.delete -> onDelete(entry.id)
                                }
                            }
                        }
                    }
                }
                true
            }
        }
    }

    fun getEntryAt(position: Int) = getItem(position)

    fun onDetached() = dismissMenu()

    abstract fun onPaste(entry: ClipboardEntry)

    abstract fun onPin(id: Int)

    abstract fun onUnpin(id: Int)

    override fun onViewDetachedFromWindow(holder: ViewHolder) {
        if (popupMenu?.parent === holder.itemView) dismissMenu()
        holder.entryUi.root.cancelGestures()
    }

    abstract fun onAddPhrase(text: String)
    abstract fun onEdit(id: Int)

    abstract fun onShare(entry: ClipboardEntry)

    abstract fun onDelete(id: Int)

}
