/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.clipboard

import ing.fuyaoskyrocket.keyboard.input.keyboardIcon
import android.view.ContextThemeWrapper
import android.view.ViewGroup
import androidx.appcompat.widget.PopupMenu
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.clipboard.db.ClipboardEntry
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.utils.DeviceUtil
import ing.fuyaoskyrocket.keyboard.utils.item
import ing.fuyaoskyrocket.keyboard.utils.styledColorOrDefault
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

    private var popupMenu: PopupMenu? = null

    class ViewHolder(val entryUi: ClipboardEntryUi) : RecyclerView.ViewHolder(entryUi.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(ClipboardEntryUi(ContextThemeWrapper(parent.context, R.style.Theme_KeyboardAppTheme), theme, entryRadius))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val entry = getItem(position)
        with(holder.entryUi) {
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
                val popup = PopupMenu(ctx, root)
                val menu = popup.menu
                val iconTint = ctx.styledColorOrDefault(android.R.attr.colorControlNormal, theme.keyTextColor)
                if (entry.pinned) {
                    menu.item(R.string.unpin, R.drawable.ic_outline_push_pin_24, iconTint) {
                        onUnpin(entry.id)
                    }
                } else {
                    menu.item(R.string.pin, theme.keyboardIcon(R.drawable.ic_baseline_push_pin_24), iconTint) {
                        onPin(entry.id)
                    }
                }
                if (!entry.sensitive) menu.item(R.string.phrase_add, R.drawable.gb_key_pin, iconTint) {
                    onAddPhrase(entry.text)
                }
                menu.item(R.string.edit, theme.keyboardIcon(R.drawable.ic_baseline_edit_24), iconTint) {
                    onEdit(entry.id)
                }
                menu.item(R.string.share, theme.keyboardIcon(R.drawable.ic_baseline_share_24), iconTint) {
                    onShare(entry)
                }
                menu.item(R.string.delete, theme.keyboardIcon(R.drawable.ic_baseline_delete_24), iconTint) {
                    onDelete(entry.id)
                }
                if (!DeviceUtil.isSamsungOneUI && !DeviceUtil.isFlyme) {
                    popup.setForceShowIcon(true)
                }
                popup.setOnDismissListener {
                    if (it === popupMenu) popupMenu = null
                }
                popupMenu?.dismiss()
                popupMenu = popup
                popup.show()
                true
            }
        }
    }

    fun getEntryAt(position: Int) = getItem(position)

    fun onDetached() {
        popupMenu?.dismiss()
        popupMenu = null
    }

    abstract fun onPaste(entry: ClipboardEntry)

    abstract fun onPin(id: Int)

    abstract fun onUnpin(id: Int)

    override fun onViewDetachedFromWindow(holder: ViewHolder) {
        holder.entryUi.root.cancelGestures()
    }

    abstract fun onAddPhrase(text: String)
    abstract fun onEdit(id: Int)

    abstract fun onShare(entry: ClipboardEntry)

    abstract fun onDelete(id: Int)

}