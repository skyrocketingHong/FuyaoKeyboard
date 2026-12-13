/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.bar.ui.idle

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout.LayoutParams
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.core.view.children
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.bar.ToolbarAction
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui

class ButtonsBarUi(override val ctx: Context, private val theme: Theme) : Ui {
    private val buttons = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        orientation = LinearLayout.HORIZONTAL
    }

    // Keep the two edge controls fixed. Only the middle row scrolls in narrow windows.
    override val root = HorizontalScrollView(ctx).apply {
        isFillViewport = false
        isHorizontalScrollBarEnabled = false
        addView(buttons, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    internal var onAction: ((ToolbarAction) -> Unit)? = null
    private var voiceButton: ToolButton? = null

    init {
        val prefs = AppPrefs.getInstance().keyboard
        val alternate = prefs.toolbarAlternateIcons.getValue()
        for (action in prefs.toolbarActions.getValue()) {
            val icon = if (action in alternate) action.alternate else action.icon
            val button = ToolButton(ctx, icon, theme, useThemeIcon = false).apply {
                contentDescription = ctx.getString(action.label)
                setOnClickListener { onAction?.invoke(action) }
            }
            if (action == ToolbarAction.Voice) voiceButton = button
            buttons.addView(button, LinearLayout.LayoutParams(ctx.dp(44), LinearLayout.LayoutParams.MATCH_PARENT))
        }
    }

    fun setPasswordField(password: Boolean) {
        voiceButton?.visibility = if (password) View.GONE else View.VISIBLE
    }

    val visibleCount get() = buttons.children.count { it.visibility == View.VISIBLE }
    val hasVisibleActions get() = visibleCount > 0

    internal fun setSlots(widths: IntArray) {
        var index = 1
        buttons.children.filter { it.visibility == View.VISIBLE }.forEach {
            val width = widths[index++]
            if (it.layoutParams.width != width) {
                it.layoutParams.width = width
                it.forceLayout()
                buttons.forceLayout()
                root.forceLayout()
            }
        }
    }
}
