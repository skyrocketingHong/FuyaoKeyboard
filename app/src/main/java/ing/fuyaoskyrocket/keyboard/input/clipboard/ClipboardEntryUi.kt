/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.clipboard

import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs

import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import com.google.android.material.textview.MaterialTextView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView
import ing.fuyaoskyrocket.keyboard.input.keyboardIcon
import ing.fuyaoskyrocket.keyboard.utils.ContinuousRoundRectDrawable
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.imageView

/** Gboard 0x7f0e0060 keeps the pin over the card, independent of the text. */
class ClipboardEntryUi(override val ctx: Context, theme: Theme, radius: Float) : Ui {

    private val label = MaterialTextView(ctx).apply {
        applyKeyboardFont()
        minLines = 1
        maxLines = 4
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 15f * AppPrefs.getInstance().keyboard.labelScale)
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setTextColor(theme.keyTextColor)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private val pin = imageView {
        setImageResource(theme.keyboardIcon(R.drawable.ic_baseline_push_pin_24))
        imageTintList = ColorStateList.valueOf(theme.keyTextColor)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override val root = CustomGestureView(ctx).apply {
        isClickable = true
        minimumHeight = dp(52)
        foreground = RippleDrawable(
            ColorStateList.valueOf(theme.keyPressHighlightColor), null,
            ContinuousRoundRectDrawable(Color.WHITE, radius)
        )
        background = ContinuousRoundRectDrawable(theme.clipboardEntryColor, radius)
        addView(label, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
        addView(pin, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.TOP or Gravity.END).apply {
            marginEnd = dp(8)
            topMargin = dp(8)
        })
    }

    fun setEntry(text: String, pinned: Boolean) {
        label.text = text
        label.setPaddingRelative(ctx.dp(12), ctx.dp(10), ctx.dp(if (pinned) 28 else 12), ctx.dp(10))
        pin.visibility = if (pinned) View.VISIBLE else View.GONE
        root.contentDescription = text
        root.stateDescription = if (pinned) ctx.getString(R.string.pin) else null
    }
}
