/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.editing

import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.keyboardIcon
import ing.fuyaoskyrocket.keyboard.input.usesGboardControls
import android.util.TypedValue
import android.graphics.Typeface
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import androidx.annotation.DrawableRes
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView
import ing.fuyaoskyrocket.keyboard.input.keyboard.classicKeyBackground
import ing.fuyaoskyrocket.keyboard.input.keyboard.insetRadiusDrawable
import ing.fuyaoskyrocket.keyboard.utils.borderDrawable
import ing.fuyaoskyrocket.keyboard.utils.pressHighlightDrawable
import ing.fuyaoskyrocket.keyboard.utils.rippleDrawable
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.wrapContent
import splitties.views.gravityCenter
import splitties.views.imageResource
import kotlin.math.max

@SuppressLint("ViewConstructor")
class TextEditingButton(
    ctx: Context,
    private val theme: Theme,
    private val rippled: Boolean,
    private val bordered: Boolean,
    private val radius: Float,
    private val altStyle: Boolean = false
) : CustomGestureView(ctx) {

    // bordered
    private val shadowWidth = dp(1)
    private val hInset = dp(4)
    private val vInset = dp(4)

    // !bordered
    private val lineWidth = max(1, dp(1) / 2)

    init {
        if (theme.usesGboardControls) {
            background = modernFace()
            foreground = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), face(theme.keyPressHighlightColor))
            }
            setPadding(0, 0, 0, 0)
        } else if (bordered) {
            val bkgColor = if (altStyle) theme.altKeyBackgroundColor else theme.keyBackgroundColor
            background = theme.classicKeyBackground(
                bkgColor,
                radius, shadowWidth, hInset, vInset
            )
            foreground = if (rippled) {
                RippleDrawable(
                    ColorStateList.valueOf(theme.keyPressHighlightColor), null,
                    insetRadiusDrawable(hInset, vInset, radius)
                )
            } else {
                StateListDrawable().apply {
                    addState(
                        intArrayOf(android.R.attr.state_pressed),
                        insetRadiusDrawable(hInset, vInset, radius, theme.keyPressHighlightColor)
                    )
                }
            }
        } else {
            background = borderDrawable(lineWidth, theme.dividerColor)
            foreground =
                if (rippled) rippleDrawable(theme.keyPressHighlightColor)
                else pressHighlightDrawable(theme.keyPressHighlightColor)
        }
    }

    private fun face(color: Int) = insetRadiusDrawable(dp(3), dp(3), dp(14f), color)

    private fun modernFace() = face(if (altStyle) theme.altKeyBackgroundColor else theme.keyBackgroundColor)

    val textView = textView {
        applyKeyboardFont {
            if (theme.usesGboardControls) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        if (theme.usesGboardControls) {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            isSingleLine = true
            isDuplicateParentStateEnabled = true
        }
        isClickable = false
        isFocusable = false
        background = null
        setTextColor(if (altStyle) theme.altKeyTextColor else theme.keyTextColor)
    }

    val imageView = imageView {
        isClickable = false
        isFocusable = false
        imageTintList = ColorStateList.valueOf(
            if (theme.usesGboardControls && !altStyle) theme.keyTextColor else theme.altKeyTextColor
        )
    }

    fun setText(id: Int) {
        if (theme.usesGboardControls && altStyle) {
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
        val size = if (theme.usesGboardControls) dp(23) else wrapContent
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
        background = if (theme.usesGboardControls) {
            StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_activated), face(theme.genericActiveBackgroundColor))
                addState(intArrayOf(), modernFace())
            }
        } else if (bordered) {
            StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_activated),
                    theme.classicKeyBackground(
                        theme.genericActiveBackgroundColor,
                        radius, shadowWidth, hInset, vInset
                    )
                )
                addState(
                    intArrayOf(android.R.attr.state_enabled),
                    theme.classicKeyBackground(
                        theme.keyBackgroundColor,
                        radius, shadowWidth, hInset, vInset
                    )
                )
            }
        } else {
            StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_activated),
                    borderDrawable(
                        lineWidth,
                        theme.dividerColor,
                        theme.genericActiveBackgroundColor
                    )
                )
                addState(
                    intArrayOf(android.R.attr.state_enabled),
                    borderDrawable(lineWidth, theme.dividerColor)
                )
            }
        }
    }
}
