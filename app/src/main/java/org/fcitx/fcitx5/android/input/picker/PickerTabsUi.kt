/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.picker

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.utils.alpha
import org.fcitx.fcitx5.android.utils.pressHighlightDrawable
import org.fcitx.fcitx5.android.utils.rippleDrawable
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui

class PickerTabsUi(
    override val ctx: Context,
    private val theme: Theme,
    private val scrollable: Boolean = true
) : Ui {

    private val keyRipple by ThemeManager.prefs.keyRippleEffect

    private val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private val scroll = if (scrollable) HorizontalScrollView(ctx).apply {
        isFillViewport = true
        isHorizontalScrollBarEnabled = false
        isFocusable = false
        addView(row, MATCH_PARENT, MATCH_PARENT)
    } else null

    override val root: View = scroll ?: row

    private var tabs = emptyList<TextView>()
    private var selected = -1

    fun setTabs(categories: List<PickerData.Category>, onClick: (Int) -> Unit) {
        row.removeAllViews()
        selected = -1
        tabs = categories.mapIndexed { index, category ->
            TextView(ctx).apply {
                setText(category.title)
                setTextColor(theme.keyTextColor)
                setTypeface(typeface, Typeface.NORMAL)
                textSize = 13f
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                minWidth = ctx.dp(44)
                setPaddingRelative(ctx.dp(8), 0, ctx.dp(8), 0)
                if (category.icon != 0) {
                    val icon = ctx.getDrawable(category.icon)?.mutate()?.apply {
                        setBounds(0, 0, ctx.dp(16), ctx.dp(16))
                        setTint(theme.keyTextColor)
                    }
                    setCompoundDrawablesRelative(icon, null, null, null)
                    compoundDrawablePadding = ctx.dp(4)
                }
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_selected), GradientDrawable().apply {
                        cornerRadius = ctx.dp(8).toFloat()
                        setColor(theme.keyTextColor.alpha(0.12f))
                    })
                }
                foreground = if (keyRipple) rippleDrawable(theme.keyPressHighlightColor)
                else pressHighlightDrawable(theme.keyPressHighlightColor)
                isFocusable = true
                setOnClickListener { onClick(index) }
                val params = if (scrollable) {
                    LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT)
                } else {
                    LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)
                }
                row.addView(this, params.apply {
                    marginStart = ctx.dp(2)
                    marginEnd = ctx.dp(2)
                })
            }
        }
    }

    fun activateTab(index: Int) {
        if (index == selected || index !in tabs.indices) return
        tabs.getOrNull(selected)?.let { updateSelection(it, false) }
        val tab = tabs[index]
        updateSelection(tab, true)
        selected = index
        scroll?.let { viewport ->
            viewport.post {
                if (tabs.getOrNull(selected) == tab) {
                    when {
                        tab.left < viewport.scrollX -> viewport.scrollTo(tab.left, 0)
                        tab.right > viewport.scrollX + viewport.width ->
                            viewport.scrollTo(tab.right - viewport.width, 0)
                    }
                }
            }
        }
    }

    private fun updateSelection(tab: TextView, active: Boolean) {
        tab.isSelected = active
        tab.setTypeface(tab.typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
    }
}
