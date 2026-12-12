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
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.usesGboardControls
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui

class ButtonsBarUi(override val ctx: Context, private val theme: Theme) : Ui {
    private val modern = theme.usesGboardControls
    private val buttons = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        orientation = LinearLayout.HORIZONTAL
    }

    // Keep the two edge controls fixed. Only the middle row scrolls in narrow windows.
    override val root = HorizontalScrollView(ctx).apply {
        isFillViewport = true
        isHorizontalScrollBarEnabled = false
        addView(buttons, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    private fun toolButton(@DrawableRes icon: Int, @StringRes label: Int) = ToolButton(ctx, icon, theme).also {
        it.contentDescription = ctx.getString(label)
        buttons.addView(it, LinearLayout.LayoutParams(ctx.dp(40), LinearLayout.LayoutParams.MATCH_PARENT, 1f))
    }

    // Undo and redo remain available in the Material editing panel.
    val undoButton = if (modern) null else toolButton(R.drawable.ic_baseline_undo_24, R.string.undo)
    val redoButton = if (modern) null else toolButton(R.drawable.ic_baseline_redo_24, R.string.redo)
    val clipboardButton = toolButton(if (modern) R.drawable.gb_key_clips else R.drawable.ic_clipboard, R.string.clipboard)
    val cursorMoveButton = toolButton(R.drawable.ic_cursor_move, R.string.text_editing)
    val themeButton = toolButton(R.drawable.ic_baseline_palette_24, R.string.theme)
    val settingsButton = if (modern) toolButton(R.drawable.gb_key_preferences, R.string.open_input_method_settings) else null
    val moreButton = toolButton(
        if (modern) R.drawable.gb_key_features else R.drawable.ic_baseline_more_horiz_24, R.string.status_area
    )
    val voiceButton = toolButton(R.drawable.ic_baseline_keyboard_voice_24, R.string.switch_to_voice_input).apply {
        visibility = View.GONE
    }
}
