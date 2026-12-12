/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.clipboard

import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import android.content.Context
import android.content.res.ColorStateList
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import com.google.android.material.button.MaterialButton
import com.google.android.material.textview.MaterialTextView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboardIcon
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui

/** Keep the enable action reachable on short landscape keyboards and with large text. */
class ClipboardInstructionUi(override val ctx: Context, theme: Theme, enabled: Boolean) : Ui {
    private val themed = ContextThemeWrapper(ctx, R.style.Theme_KeyboardAppTheme)
    val enableButton = if (enabled) null else MaterialButton(themed).apply {
        applyKeyboardFont()
        setText(R.string.clipboard_enable)
        isAllCaps = false
        backgroundTintList = ColorStateList.valueOf(theme.accentKeyBackgroundColor)
        setTextColor(theme.accentKeyTextColor)
    }

    override val root = ScrollView(ctx).apply {
        isFillViewport = true
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(8), dp(20), dp(8))
            addView(MaterialTextView(themed).apply {
                applyKeyboardFont()
                setText(if (enabled) R.string.instruction_copy else R.string.instruction_enable_clipboard_listening)
                gravity = Gravity.CENTER
                textSize = 15f
                setTextColor(theme.keyTextColor)
                if (enabled) {
                    val icon = themed.getDrawable(theme.keyboardIcon(R.drawable.ic_clipboard))?.mutate()
                    icon?.setTint(theme.keyTextColor)
                    icon?.setBounds(0, 0, dp(32), dp(32))
                    setCompoundDrawablesRelative(null, icon, null, null)
                    compoundDrawablePadding = dp(10)
                }
            })
            enableButton?.let { button ->
                addView(button, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) })
            }
        })
    }
}
