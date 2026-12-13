/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.bar.ui.idle

import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.clipboard.db.ClipboardEntry
import ing.fuyaoskyrocket.keyboard.data.clipboard.extractClipboardNumbers
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView
import ing.fuyaoskyrocket.keyboard.input.keyboardIcon
import ing.fuyaoskyrocket.keyboard.utils.ContinuousRoundRectDrawable
import ing.fuyaoskyrocket.keyboard.utils.pressHighlightDrawable
import ing.fuyaoskyrocket.keyboard.utils.rippleDrawable
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui

private const val MAX_PREVIEW_LENGTH = 42

class ClipboardSuggestionUi(override val ctx: Context, private val theme: Theme) : Ui {

    private val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }

    override val root = HorizontalScrollView(ctx).apply {
        isFillViewport = true
        isHorizontalScrollBarEnabled = false
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(12))
        addView(row, WRAP_CONTENT, MATCH_PARENT)
    }

    private fun addChip(label: String, @DrawableRes icon: Int, onClick: () -> Unit): CustomGestureView {
        val preview = label.take(MAX_PREVIEW_LENGTH)
        val chip = CustomGestureView(ctx).apply {
            contentDescription = preview
            addView(TextView(ctx).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                applyKeyboardFont()
                text = preview
                gravity = Gravity.CENTER
                isSingleLine = true
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 14f * AppPrefs.getInstance().keyboard.labelScale)
                maxWidth = dp(156)
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(theme.keyTextColor)
                setPadding(dp(12), 0, dp(12), 0)
                compoundDrawablePadding = dp(8)
                val drawable = ctx.getDrawable(icon)?.mutate()?.apply {
                    setTint(theme.keyTextColor)
                    setBounds(0, 0, ctx.dp(18), ctx.dp(18))
                }
                setCompoundDrawablesRelative(drawable, null, null, null)
            }, WRAP_CONTENT, MATCH_PARENT)
            background = ContinuousRoundRectDrawable(theme.clipboardEntryColor, dp(16f))
            clipToOutline = true
            foreground = if (KeyboardMotion.shouldAnimate()) rippleDrawable(theme.keyPressHighlightColor)
                else pressHighlightDrawable(theme.keyPressHighlightColor)
            setOnClickListener { onClick() }
        }
        row.addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, ctx.dp(32)).apply {
            if (row.childCount > 0) marginStart = ctx.dp(8)
        })
        return chip
    }

    fun show(
        entry: ClipboardEntry,
        maskSensitive: Boolean,
        extractNumbers: Boolean,
        onPaste: (String) -> Unit,
        onEdit: () -> Unit
    ) {
        clear()
        val masked = entry.sensitive && maskSensitive
        val label = if (masked) {
            ClipboardEntry.BULLET.repeat(minOf(MAX_PREVIEW_LENGTH, entry.text.length))
        } else {
            entry.text
        }
        addChip(label, theme.keyboardIcon(R.drawable.ic_clipboard)) { onPaste(entry.text) }
            .setOnLongClickListener {
                onEdit()
                true
            }
        if (extractNumbers) {
            extractClipboardNumbers(entry.text, masked).forEach { token ->
                addChip(token, R.drawable.ic_clipboard_number) { onPaste(token) }
            }
        }
    }

    fun clear() {
        root.scrollTo(0, 0)
        row.removeAllViews()
    }
}
