/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.editing

import android.widget.LinearLayout
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.verticalLayout
import ing.fuyaoskyrocket.keyboard.input.usesGboardControls
import android.content.Context
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.InputFeedbacks
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.above
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.leftOfParent
import splitties.views.dsl.constraintlayout.leftToRightOf
import splitties.views.dsl.constraintlayout.rightOfParent
import splitties.views.dsl.constraintlayout.rightToLeftOf
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams

class TextEditingUi(
    override val ctx: Context,
    private val theme: Theme,
    private val ripple: Boolean,
    private val border: Boolean,
    private val radius: Float
) : Ui {

    private fun textButton(@StringRes id: Int, altStyle: Boolean = false) =
        TextEditingButton(ctx, theme, ripple, border, radius, altStyle).apply {
            setText(id)
        }

    private fun iconButton(@DrawableRes icon: Int, altStyle: Boolean = false) =
        TextEditingButton(ctx, theme, ripple, border, radius, altStyle).apply {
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

    val undoButton = if (theme.usesGboardControls) iconButton(R.drawable.ic_baseline_undo_24).apply {
        contentDescription = ctx.getString(R.string.undo)
    } else null

    val redoButton = if (theme.usesGboardControls) iconButton(R.drawable.ic_baseline_redo_24).apply {
        contentDescription = ctx.getString(R.string.redo)
    } else null

    // Keep all directional targets the same size, with Select in the center.
    private fun editingPad() = horizontalLayout {
        val side = dp(3)
        setPadding(side, side, side, side)
        val directions = verticalLayout {
            listOf(
                listOf(homeButton, upButton, endButton),
                listOf(leftButton, selectButton, rightButton),
                listOf(requireNotNull(undoButton), downButton, requireNotNull(redoButton)),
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

    override val root: View = if (theme.usesGboardControls) editingPad() else constraintLayout {
        add(leftButton, lParams {
            topOfParent()
            leftOfParent()
            above(homeButton)
            rightToLeftOf(selectButton)
        })
        add(upButton, lParams {
            topOfParent()
            leftToRightOf(leftButton)
            above(selectButton)
            rightToLeftOf(rightButton)
        })
        add(selectButton, lParams {
            below(upButton)
            leftToRightOf(leftButton)
            above(downButton)
            rightToLeftOf(rightButton)
        })
        add(downButton, lParams {
            below(selectButton)
            leftToRightOf(leftButton)
            above(homeButton)
            rightToLeftOf(rightButton)
        })
        add(rightButton, lParams {
            topOfParent()
            leftToRightOf(selectButton)
            above(endButton)
            rightToLeftOf(copyButton)
        })

        add(homeButton, lParams {
            below(downButton)
            leftOfParent()
            bottomOfParent()
            rightToLeftOf(endButton)
        })
        add(endButton, lParams {
            below(downButton)
            leftToRightOf(homeButton)
            bottomOfParent()
            rightToLeftOf(backspaceButton)
        })

        add(selectAllButton, lParams {
            topOfParent()
            leftToRightOf(rightButton)
            rightOfParent()
            above(cutButton)
            matchConstraintPercentWidth = 0.3f
        })
        add(cutButton, lParams {
            below(selectAllButton)
            leftToRightOf(rightButton)
            rightOfParent()
            above(copyButton)
            matchConstraintPercentWidth = 0.3f
        })
        add(copyButton, lParams {
            below(cutButton)
            leftToRightOf(rightButton)
            rightOfParent()
            above(pasteButton)
            matchConstraintPercentWidth = 0.3f
        })
        add(pasteButton, lParams {
            below(copyButton)
            leftToRightOf(rightButton)
            rightOfParent()
            above(backspaceButton)
            matchConstraintPercentWidth = 0.3f
        })
        add(backspaceButton, lParams {
            below(pasteButton)
            leftToRightOf(rightButton)
            rightOfParent()
            bottomOfParent()
            matchConstraintPercentWidth = 0.3f
        })
    }

    fun updateSelection(hasSelection: Boolean, userSelection: Boolean) {
        selectButton.isActivated = (hasSelection || userSelection)
        selectButton.isSelected = selectButton.isActivated
        if (hasSelection) {
            selectAllButton.apply {
                visibility = View.GONE
            }
            cutButton.apply {
                visibility = View.VISIBLE
            }
        } else {
            selectAllButton.apply {
                visibility = View.VISIBLE
            }
            cutButton.apply {
                visibility = View.GONE
            }
        }
    }

    val clipboardButton = ToolButton(ctx, R.drawable.ic_clipboard, theme).apply {
        contentDescription = ctx.getString(R.string.clipboard)
    }

    val extension = horizontalLayout {
        add(clipboardButton, lParams(dp(40), dp(40)))
    }
}
