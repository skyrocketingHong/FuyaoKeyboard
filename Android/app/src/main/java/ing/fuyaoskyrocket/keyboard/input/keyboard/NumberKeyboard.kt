/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.popup.PopupAction

@SuppressLint("ViewConstructor")
class NumberKeyboard(
    context: Context,
    theme: Theme,
) : BaseKeyboard(
    context, theme,
    KeyboardLayouts.numberRows(
        context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
        context.landscapeLayout()
    ),
    mainKeyboard = true
) {

    companion object {
        const val Name = "Number"

    }

    val backspace: ImageKeyView by lazy { findViewById(R.id.button_backspace) }
    val space: ImageKeyView by lazy { findViewById(R.id.button_mini_space) }
    val `return`: ImageKeyView by lazy { findViewById(R.id.button_return) }

    override fun onReturnDrawableUpdate(returnDrawable: Int) {
        super.onReturnDrawableUpdate(returnDrawable)
        `return`.setIcon(returnDrawable)
    }

    override fun onPopupAction(action: PopupAction) {
        if (action !is PopupAction.PreviewAction && action !is PopupAction.PreviewUpdateAction) {
            super.onPopupAction(action)
        }
    }

}
