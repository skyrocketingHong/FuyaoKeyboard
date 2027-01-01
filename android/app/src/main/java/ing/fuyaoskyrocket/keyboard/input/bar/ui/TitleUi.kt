/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.bar.ui

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.KeyboardWeight
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui

class TitleUi(override val ctx: Context, theme: Theme) : Ui {
    private val backButton = ToolButton(ctx, R.drawable.ic_ms_arrow_back, theme).apply {
        contentDescription = ctx.getString(R.string.back_to_keyboard)
    }
    private val titleText = TextView(ctx).apply {
        applyKeyboardFont(KeyboardWeight.Title)
        setTextColor(theme.keyTextColor)
        gravity = Gravity.CENTER_VERTICAL
        textSize = 16f
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        setPaddingRelative(dp(6), 0, dp(6), 0)
    }
    private var extension: View? = null

    override val root = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(backButton, dp(44), MATCH_PARENT)
        addView(titleText, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
    }

    fun setReturnButtonOnClickListener(block: () -> Unit) {
        backButton.setOnClickListener { block() }
    }

    fun setTitle(title: String) {
        titleText.text = title
    }

    fun addExtension(view: View, showTitle: Boolean) {
        check(extension == null) { "TitleBar extension is already present" }
        backButton.isVisible = showTitle
        titleText.isVisible = showTitle
        if (showTitle) view.minimumWidth = maxOf(view.minimumWidth, ctx.dp(44))
        extension = view
        root.addView(view, if (showTitle) WRAP_CONTENT else MATCH_PARENT, MATCH_PARENT)
    }

    fun removeExtension() {
        extension?.let(root::removeView)
        extension = null
        backButton.isVisible = true
        titleText.isVisible = true
    }
}
