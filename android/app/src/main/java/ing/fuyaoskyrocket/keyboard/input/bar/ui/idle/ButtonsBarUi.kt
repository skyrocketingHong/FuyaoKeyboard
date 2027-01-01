/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.bar.ui.idle

import ing.fuyaoskyrocket.keyboard.input.panelLabel
import ing.fuyaoskyrocket.keyboard.rime.RimeMenuSwitch
import android.util.TypedValue

import android.content.Context
import android.content.res.Configuration
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout.LayoutParams
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.core.view.children
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.bar.ToolbarAction
import ing.fuyaoskyrocket.keyboard.input.bar.toolbarResources
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui

class ButtonsBarUi(override val ctx: Context, theme: Theme) : Ui {
    private val buttons = LinearLayout(ctx).apply {
        isBaselineAligned = false
        gravity = Gravity.CENTER_VERTICAL
        orientation = LinearLayout.HORIZONTAL
    }

    // Keep the two edge controls fixed. Only the middle row scrolls in narrow windows,
    // where buttons leave under a soft edge instead of a hard cut.
    override val root = HorizontalScrollView(ctx).apply {
        isFillViewport = false
        isHorizontalScrollBarEnabled = false
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(ctx.dp(16))
        addView(buttons, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    internal var onAction: ((ToolbarAction, View) -> Unit)? = null
    private val prefs = AppPrefs.getInstance().keyboard
    private val alternate = prefs.toolbarAlternateIcons.getValue()
    private val items = prefs.toolbarActions.getValue().filter {
        when (it) {
            ToolbarAction.Landscape -> ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            ToolbarAction.Inspector -> AppPrefs.getInstance().internal.editorInfoInspector.getValue()
            else -> true
        }
    }
    val needsSwitches = items.any { it.option != null }
    private var privateField = false
    private var switches = emptyMap<String, RimeMenuSwitch>()

    init {
        val labels = ctx.toolbarResources()
        for (action in items) {
            val button = if (action.useSymbol(alternate)) {
                ctx.panelLabel(theme, "", 16f).apply {
                    useLetterMetrics = true
                    setPadding(dp(3), 0, dp(3), 0)
                }
            } else ToolButton(ctx, action.iconFor(alternate), theme).apply {
                if (action == ToolbarAction.Voice) useHeaderStyle(microphone = true)
            }
            button.contentDescription = labels.getString(action.label)
            button.setOnClickListener { onAction?.invoke(action, it) }
            buttons.addView(button, LinearLayout.LayoutParams(ctx.dp(44), LinearLayout.LayoutParams.MATCH_PARENT))
        }
        refresh()
    }

    internal fun updateSwitches(available: List<RimeMenuSwitch>) {
        switches = available.associateBy { it.name }
        refresh()
    }

    fun setPasswordField(password: Boolean) {
        privateField = password
        refresh()
    }

    private fun refresh() {
        items.forEachIndexed { index, action ->
            val view = buttons.getChildAt(index)
            val option = switches[action.option]
            val hidden = (action.option != null && option == null) ||
                (privateField && (action == ToolbarAction.Voice || action == ToolbarAction.Phrases ||
                    action == ToolbarAction.Convert ||
                    action.option != null || action == ToolbarAction.Schema || action == ToolbarAction.Model))
            view.visibility = if (hidden) View.GONE else View.VISIBLE
            if (option != null) {
                view.contentDescription = option.label
                if (view is android.widget.TextView) view.text = option.icon
            }
        }
    }

    internal fun alignIcons(sizeDp: Int) {
        for (button in buttons.children) {
            when (button) {
                is ToolButton -> button.alignInToolbar(sizeDp)
                is android.widget.TextView -> button.setTextSize(TypedValue.COMPLEX_UNIT_DIP,
                    sizeDp.coerceIn(ToolbarAction.iconSizeRange) * .74f)
            }
        }
    }

    val visibleCount get() = buttons.children.count { it.visibility == View.VISIBLE }
    val hasVisibleActions get() = visibleCount > 0

    internal fun setSlots(widths: IntArray, gutter: Int, gapAfter: Int = 0, gapPx: Int = 0) {
        buttons.setPadding(gutter, 0, gutter, 0)
        val rtl = buttons.layoutDirection == View.LAYOUT_DIRECTION_RTL
        var index = 1
        buttons.children.forEach {
            val params = it.layoutParams as LinearLayout.LayoutParams
            val visible = it.visibility == View.VISIBLE
            val gap = if (visible && index == gapAfter) gapPx else 0
            val left = if (rtl) gap else 0
            val right = if (rtl) 0 else gap
            val width = if (visible) widths[index++] else params.width
            if (params.width != width || params.leftMargin != left || params.rightMargin != right) {
                params.width = width
                params.leftMargin = left
                params.rightMargin = right
                it.forceLayout()
                buttons.forceLayout()
                root.forceLayout()
            }
        }
    }
}
