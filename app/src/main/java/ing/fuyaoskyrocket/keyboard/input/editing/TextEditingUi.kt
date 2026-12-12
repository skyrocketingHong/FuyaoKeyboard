/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.editing

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.InputFeedbacks
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.verticalLayout

class TextEditingUi(
    override val ctx: Context,
    private val theme: Theme,
) : Ui {

    private fun textButton(@StringRes id: Int, altStyle: Boolean = false) =
        TextEditingButton(ctx, theme, altStyle).apply {
            setText(id)
        }

    private fun iconButton(@DrawableRes icon: Int, altStyle: Boolean = false) =
        TextEditingButton(ctx, theme, altStyle).apply {
            setIcon(icon)
        }

    val upButton = iconButton(R.drawable.ic_baseline_keyboard_arrow_up_24).apply {
        contentDescription = ctx.getString(R.string.move_cursor_up)
    }

    val rightButton = iconButton(R.drawable.ic_baseline_keyboard_arrow_right_24).apply {
        contentDescription = ctx.getString(R.string.move_cursor_right)
    }

    val downButton = iconButton(R.drawable.ic_baseline_keyboard_arrow_down_24).apply {
        contentDescription = ctx.getString(R.string.move_cursor_down)
    }

    val leftButton = iconButton(R.drawable.ic_baseline_keyboard_arrow_left_24).apply {
        contentDescription = ctx.getString(R.string.move_cursor_left)
    }

    val selectButton = textButton(R.string.select).apply {
        enableActivatedState()
    }

    val homeButton = iconButton(R.drawable.ic_baseline_first_page_24).apply {
        contentDescription = ctx.getString(R.string.move_cursor_to_start)
    }

    val endButton = iconButton(R.drawable.ic_baseline_last_page_24).apply {
        contentDescription = ctx.getString(R.string.move_cursor_to_end)
    }

    val selectAllButton = textButton(android.R.string.selectAll, altStyle = true)

    val cutButton = textButton(android.R.string.cut, altStyle = true).apply {
        visibility = View.GONE
    }

    val copyButton = textButton(android.R.string.copy, altStyle = true)

    val pasteButton = textButton(android.R.string.paste, altStyle = true)

    val backspaceButton = iconButton(R.drawable.ic_baseline_backspace_24, altStyle = true).apply {
        soundEffect = InputFeedbacks.SoundEffect.Delete
        contentDescription = ctx.getString(R.string.backspace)
    }

    val undoButton = iconButton(R.drawable.ic_baseline_undo_24).apply {
        contentDescription = ctx.getString(R.string.undo)
    }

    val redoButton = iconButton(R.drawable.ic_baseline_redo_24).apply {
        contentDescription = ctx.getString(R.string.redo)
    }

    // Keep all directional targets the same size, with Select in the center.
    private fun editingPad() = horizontalLayout {
        val side = dp(3)
        setPadding(side, side, side, side)
        val directions = verticalLayout {
            listOf(
                listOf(homeButton, upButton, endButton),
                listOf(leftButton, selectButton, rightButton),
                listOf(undoButton, downButton, redoButton),
            ).forEach { keys ->
                add(horizontalLayout {
                    keys.forEach { key -> add(key, LinearLayout.LayoutParams(0, matchParent, 1f)) }
                }, LinearLayout.LayoutParams(matchParent, 0, 1f))
            }
        }
        val actions = verticalLayout {
            listOf(selectAllButton, cutButton, copyButton, pasteButton, backspaceButton).forEach { key ->
                add(key, LinearLayout.LayoutParams(matchParent, 0, 1f))
            }
        }
        add(directions, LinearLayout.LayoutParams(0, matchParent, 3f))
        add(actions, LinearLayout.LayoutParams(0, matchParent, 1f))
    }

    override val root: View = editingPad()

    fun updateSelection(hasSelection: Boolean, userSelection: Boolean) {
        selectButton.isActivated = hasSelection || userSelection
        selectButton.isSelected = selectButton.isActivated
        selectAllButton.visibility = if (hasSelection) View.GONE else View.VISIBLE
        cutButton.visibility = if (hasSelection) View.VISIBLE else View.GONE
    }

    val clipboardButton = ToolButton(ctx, R.drawable.ic_clipboard, theme).apply {
        contentDescription = ctx.getString(R.string.clipboard)
    }

    val extension = horizontalLayout {
        add(clipboardButton, lParams(dp(44), matchParent))
    }
}
