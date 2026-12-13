/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.editing

import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import androidx.annotation.DrawableRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.KeyboardWeight
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView
import ing.fuyaoskyrocket.keyboard.input.keyboard.GlassRole
import ing.fuyaoskyrocket.keyboard.input.keyboard.frostedSurface
import ing.fuyaoskyrocket.keyboard.input.keyboard.insetRadiusDrawable
import ing.fuyaoskyrocket.keyboard.input.keyboardIcon
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.wrapContent
import splitties.views.gravityCenter
import splitties.views.imageResource

@SuppressLint("ViewConstructor")
class TextEditingButton(
    ctx: Context,
    private val theme: Theme,
    private val altStyle: Boolean = false
) : CustomGestureView(ctx) {

    init {
        background = modernFace()
        foreground = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), face(theme.keyPressHighlightColor))
        }
        setPadding(0, 0, 0, 0)
    }

    private fun face(color: Int) = insetRadiusDrawable(dp(3), dp(3), dp(14f), color)

    private fun modernFace() = face(theme.frostedSurface(
        if (altStyle) theme.altKeyBackgroundColor else theme.keyBackgroundColor,
        if (altStyle) GlassRole.Function else GlassRole.Letter
    ))

    val textView = textView {
        applyKeyboardFont(KeyboardWeight.Medium) {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 15f * AppPrefs.getInstance().keyboard.labelScale)
        isSingleLine = true
        isDuplicateParentStateEnabled = true
        isClickable = false
        isFocusable = false
        background = null
        setTextColor(if (altStyle) theme.altKeyTextColor else theme.keyTextColor)
    }

    val imageView = imageView {
        isClickable = false
        isFocusable = false
        imageTintList = ColorStateList.valueOf(
            if (!altStyle) theme.keyTextColor else theme.altKeyTextColor
        )
    }

    fun setText(id: Int) {
        if (altStyle) {
            val actionIcon = when (id) {
                android.R.string.cut -> R.drawable.gb_key_cut
                android.R.string.copy -> R.drawable.gb_key_copy
                android.R.string.paste -> R.drawable.gb_key_paste
                android.R.string.selectAll -> R.drawable.gb_key_select_all
                else -> null
            }
            if (actionIcon != null) {
                contentDescription = context.getString(id)
                setIcon(actionIcon)
                return
            }
        }
        textView.setText(id)
        removeView(imageView)
        add(textView, lParams(wrapContent, wrapContent, gravityCenter))
    }

    fun setIcon(@DrawableRes icon: Int) {
        imageView.imageResource = theme.keyboardIcon(icon)
        removeView(textView)
        val size = dp(24)
        add(imageView, lParams(size, size, gravityCenter))
    }

    fun enableActivatedState() {
        textView.setTextColor(
            ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_activated),
                    intArrayOf(android.R.attr.state_enabled)
                ),
                intArrayOf(
                    theme.genericActiveForegroundColor,
                    if (altStyle) theme.altKeyTextColor else theme.keyTextColor
                )
            )
        )
        imageView.imageTintList = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_activated),
                intArrayOf(android.R.attr.state_enabled)
            ),
            intArrayOf(
                theme.genericActiveForegroundColor,
                theme.altKeyTextColor
            )
        )
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_activated), face(theme.genericActiveBackgroundColor))
            addState(intArrayOf(), modernFace())
        }
    }
}
