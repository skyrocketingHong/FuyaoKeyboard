/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.status

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.hasKeyBorders
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardForeground
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardPanelColor
import ing.fuyaoskyrocket.keyboard.input.KeyboardWeight
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.bar.ToolbarAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView
import ing.fuyaoskyrocket.keyboard.input.keyboard.GlassRole
import ing.fuyaoskyrocket.keyboard.input.keyboard.frostedSurface
import ing.fuyaoskyrocket.keyboard.input.keyboard.insetRadiusDrawable
import ing.fuyaoskyrocket.keyboard.input.keyboard.radiusDrawable
import ing.fuyaoskyrocket.keyboard.input.panelLabel
import ing.fuyaoskyrocket.keyboard.utils.alpha
import kotlin.math.ceil
import splitties.dimensions.dp

/** Use the actual panel width, including after a fold, a resize or a switch to floating mode. */
internal fun quickColumns(widthPx: Int, minimumPx: Int) = (widthPx / minimumPx.coerceAtLeast(1)).coerceIn(1, 8)

internal class StatusAreaAdapter(context: Context, private val theme: Theme, width: Int) :
    RecyclerView.Adapter<StatusAreaAdapter.Holder>() {
    private val iconSize = AppPrefs.getInstance().keyboard.toolbarIconSize.getValue().coerceIn(ToolbarAction.iconSizeRange)
    private val wellSize = maxOf(36, iconSize + 12)
    private val labelSp = 12f
    private val metrics = context.resources.displayMetrics
    private val labelDp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, labelSp, metrics) / metrics.density
    private val minimum = context.dp(maxOf(78, ceil(6 * labelDp + 8).toInt()))
    // ExpandedGrid uses this upper bound to lay out an extra row for edge blur. GridLayoutManager
    // sizes each actual row to its tallest caption, so short labels need no empty second line.
    val rowHeightDp = wellSize + 16 + ceil(2.6f * labelDp).toInt()
    val manager = GridLayoutManager(context, quickColumns(width, minimum))
    private val plate = theme.frostedSurface(theme.keyBackgroundColor, GlassRole.Letter)
    private val active = theme.frostedSurface(theme.genericActiveBackgroundColor, GlassRole.Action)
    private val panel = theme.keyboardPanelColor(theme.hasKeyBorders) or Color.BLACK
    private val ink = keyboardForeground(ColorUtils.compositeColors(plate, panel), theme.keyTextColor)
    private val accent = ColorUtils.compositeColors(active, panel)
    private val onActive = keyboardForeground(accent, theme.genericActiveForegroundColor)
    private val caption = keyboardForeground(panel, theme.candidateTextColor)

    fun resize(width: Int) {
        val count = quickColumns(width, minimum)
        if (manager.spanCount != count) manager.spanCount = count
    }

    var entries = emptyList<StatusAreaEntry>()
        @SuppressLint("NotifyDataSetChanged")
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    /** A single gesture and accessibility target contains the icon, switch state and caption. */
    private class Button(context: Context) : CustomGestureView(context) {
        var checked: Boolean? = null

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.className = android.widget.Button::class.java.name
            checked?.let {
                info.className = CheckBox::class.java.name
                info.isCheckable = true
                info.setChecked(if (it) AccessibilityNodeInfo.CHECKED_STATE_TRUE else AccessibilityNodeInfo.CHECKED_STATE_FALSE)
            }
        }
    }

    inner class Holder(context: Context) : RecyclerView.ViewHolder(Button(context)) {
        private val button = itemView as Button
        private val icon = ImageView(context)
        private val glyph = context.panelLabel(theme, "", iconSize * .74f)
        private val badge = ImageView(context)
        private val label = TextView(context).apply {
            applyKeyboardFont(KeyboardWeight.Medium)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, labelSp)
            setTextColor(caption)
            gravity = Gravity.CENTER_HORIZONTAL
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        private val well = FrameLayout(context)

        init {
            fun square(size: Int) = FrameLayout.LayoutParams(context.dp(size), context.dp(size), Gravity.CENTER)
            val top = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            val art = FrameLayout(context).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                addView(well, square(wellSize))
                well.addView(icon, square(iconSize))
                well.addView(glyph, square(wellSize - 8))
                addView(badge, FrameLayout.LayoutParams(context.dp(15), context.dp(15), Gravity.TOP or Gravity.END))
            }
            label.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            button.apply {
                isFocusable = true
                layoutParams = GridLayoutManager.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT)
                addView(art, FrameLayout.LayoutParams(dp(wellSize + 12), dp(wellSize + 4), top).apply {
                    topMargin = context.dp(3)
                })
                addView(label, FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, top).apply {
                    topMargin = context.dp(wellSize + 8)
                    bottomMargin = context.dp(7)
                    leftMargin = context.dp(4)
                    rightMargin = leftMargin
                })
                foreground = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_pressed), insetRadiusDrawable(dp(3), dp(2), dp(14f), theme.keyPressHighlightColor))
                    addState(intArrayOf(android.R.attr.state_focused), insetRadiusDrawable(dp(3), dp(2), dp(14f), theme.keyTextColor.alpha(.12f)))
                }
            }
        }

        fun bind(entry: StatusAreaEntry) {
            button.cancelGestures()
            val selected = entry.checked == true
            button.checked = entry.checked
            button.contentDescription = entry.description
            button.isActivated = selected
            label.text = entry.label
            val tint = if (selected) onActive else ink
            val radius = button.dp(13f)
            well.background = radiusDrawable(radius, if (selected) active else plate)
            icon.isVisible = entry.symbol == null
            glyph.isVisible = entry.symbol != null
            if (entry.symbol != null) {
                glyph.setTextColor(tint)
                glyph.text = entry.symbol
            } else {
                icon.setImageResource(entry.icon)
                icon.setColorFilter(tint)
            }
            badge.isVisible = entry.checked != null
            if (entry.checked != null) {
                badge.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (selected) accent else panel)
                    setStroke(maxOf(1, button.dp(1)), if (selected) panel else ink.alpha(.55f))
                }
                badge.setImageResource(if (selected) R.drawable.ic_ms_check else 0)
                badge.setColorFilter(onActive)
                badge.setPadding(button.dp(2), button.dp(2), button.dp(2), button.dp(2))
            }
            button.setOnClickListener {
                if (entries.getOrNull(bindingAdapterPosition) === entry) entry.select(it)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(parent.context)
    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(entries[position])
    override fun getItemCount() = entries.size
}
