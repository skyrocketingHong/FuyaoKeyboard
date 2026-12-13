/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.picker

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.KeyboardWeight
import ing.fuyaoskyrocket.keyboard.input.keyboardIcon
import ing.fuyaoskyrocket.keyboard.utils.ContinuousRoundRectDrawable
import ing.fuyaoskyrocket.keyboard.utils.alpha
import ing.fuyaoskyrocket.keyboard.utils.pressHighlightDrawable
import ing.fuyaoskyrocket.keyboard.utils.rippleDrawable
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui

class PickerTabsUi(
    override val ctx: Context,
    private val theme: Theme,
    private val scrollable: Boolean = true
) : Ui {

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

    private var tabs = emptyList<View>()
    private var selected = -1

    fun setTabs(categories: List<PickerData.Category>, onClick: (Int) -> Unit) {
        row.removeAllViews()
        selected = -1
        tabs = categories.mapIndexed { index, category ->
            val iconTab = scrollable && category.icon != 0
            val tab = if (iconTab) ImageView(ctx).apply {
                contentDescription = ctx.getString(category.title)
                tooltipText = contentDescription
                setImageResource(theme.keyboardIcon(category.icon))
                imageTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
                    intArrayOf(theme.keyTextColor, theme.keyTextColor.alpha(.72f))
                )
                minimumWidth = ctx.dp(36)
                setPadding(ctx.dp(8), 0, ctx.dp(8), 0)
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = StateListDrawable().apply {
                    val indicator = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(theme.keyTextColor.alpha(.12f))
                    }
                    addState(intArrayOf(android.R.attr.state_selected), LayerDrawable(arrayOf(indicator)).apply {
                        setLayerSize(0, ctx.dp(32), ctx.dp(32))
                        setLayerGravity(0, Gravity.CENTER)
                    })
                }
            } else TextView(ctx).apply {
                setText(category.title)
                setTextColor(theme.keyTextColor)
                applyKeyboardFont { setTypeface(typeface, Typeface.NORMAL) }
                textSize = 13f
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                minWidth = ctx.dp(44)
                setPaddingRelative(ctx.dp(8), 0, ctx.dp(8), 0)
                if (category.icon != 0) {
                    val icon = ctx.getDrawable(theme.keyboardIcon(category.icon))?.mutate()?.apply {
                        setBounds(0, 0, ctx.dp(16), ctx.dp(16))
                        setTint(theme.keyTextColor)
                    }
                    setCompoundDrawablesRelative(icon, null, null, null)
                    compoundDrawablePadding = ctx.dp(4)
                }
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_selected), ContinuousRoundRectDrawable(
                        theme.keyTextColor.alpha(0.12f), ctx.dp(18f)
                    ))
                }
            }
            tab.apply {
                foreground = if (KeyboardMotion.shouldAnimate()) rippleDrawable(theme.keyPressHighlightColor)
                else pressHighlightDrawable(theme.keyPressHighlightColor)
                isFocusable = true
                setOnClickListener { onClick(index) }
                val params = if (iconTab) {
                    LinearLayout.LayoutParams(ctx.dp(36), MATCH_PARENT)
                } else if (scrollable) {
                    LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT)
                } else {
                    LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)
                }
                row.addView(this, params.apply {
                    if (!iconTab) {
                        marginStart = ctx.dp(2)
                        marginEnd = ctx.dp(2)
                    }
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

    private fun updateSelection(tab: View, active: Boolean) {
        tab.isSelected = active
        if (tab is TextView) tab.applyKeyboardFont(if (active) KeyboardWeight.Medium else KeyboardWeight.Regular) {
            setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
        }
    }
}
