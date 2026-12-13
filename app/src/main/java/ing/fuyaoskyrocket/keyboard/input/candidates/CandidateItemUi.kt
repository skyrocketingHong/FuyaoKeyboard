/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.candidates

import android.view.Gravity
import android.widget.LinearLayout
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.utils.alpha
import kotlin.math.roundToInt

import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.StateListDrawable
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.AutoScaleTextView
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.KeyboardWeight
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView
import ing.fuyaoskyrocket.keyboard.input.keyboard.insetRadiusDrawable
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.gravityCenter
import splitties.views.setPaddingDp

class CandidateItemUi(
    override val ctx: Context, val theme: Theme,
    fontSize: Int = AppPrefs.getInstance().keyboard.softCandidateFontSize.getValue(),
    indexSize: Int = AppPrefs.getInstance().keyboard.candidateIndexFontSize.getValue(),
    showIndex: Boolean = AppPrefs.getInstance().keyboard.showCandidateIndex.getValue(),
    compact: Boolean = false
) : Ui {

    private val text = view(::AutoScaleTextView) {
        scaleMode = AutoScaleTextView.Mode.Proportional
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, fontSize.coerceIn(12, 28).toFloat())
        applyKeyboardFont(KeyboardWeight.Regular) {
            typeface = Typeface.create(Typeface.SANS_SERIF, 450, false)
        }
        isSingleLine = true
        gravity = gravityCenter
        setTextColor(theme.candidateTextColor)
    }

    private val index = if (!showIndex) null else view(::AutoScaleTextView) {
        applyKeyboardFont()
        fontFeatureSettings = "tnum"
        if (compact) maxWidth = dp(22)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, indexSize.coerceIn(8, 18).toFloat())
        setTextColor(theme.candidateTextColor.alpha(.58f))
        gravity = Gravity.CENTER
        scaleMode = AutoScaleTextView.Mode.Proportional
    }

    override val root = view(::CustomGestureView) {
        minimumWidth = dp(44)
        val side = if (compact) 3 else 10
        setPaddingDp(side, 0, side, 0)
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed),
                insetRadiusDrawable(dp(2), dp(4), dp(10f), theme.keyPressHighlightColor))
            val color = when {
                !ThemeManager.prefs.blurKeyboard.getValue() -> theme.keyTextColor.alpha(.08f)
                theme.isDark -> 0x29ffffff
                else -> 0xd9ffffff.toInt()
            }
            addState(intArrayOf(android.R.attr.state_activated), insetRadiusDrawable(dp(2), dp(4), dp(10f), color))
        }

        /**
         * candidate long press feedback is handled by [ing.fuyaoskyrocket.keyboard.input.BaseInputView.showCandidateActionMenu]
         */
        longPressFeedbackEnabled = false

        val labels = LinearLayout(ctx).apply {
            isBaselineAligned = false
            gravity = gravityCenter
            layoutDirection = android.view.View.LAYOUT_DIRECTION_LTR
            index?.let { addView(it, LinearLayout.LayoutParams(wrapContent, matchParent).apply {
                rightMargin = ctx.dp(2.5f).roundToInt()
            }) }
            addView(text, LinearLayout.LayoutParams(wrapContent, matchParent, 1f))
        }
        add(labels, lParams(wrapContent, matchParent) { gravity = gravityCenter })
    }

    fun updateCandidate(candidate: CandidateWord, absoluteIndex: Int) {
        root.isActivated = absoluteIndex == 0
        index?.text = candidateNumber(absoluteIndex)
        val fg = theme.candidateTextColor
        val altFg = theme.candidateCommentColor
        text.text = buildSpannedString {
            color(fg) {
                append(candidate.text)
            }
            if (candidate.comment.isNotBlank()) {
                if (candidate.spaceBetweenComment) {
                    append(" ")
                }
                color(altFg) {
                    append(candidate.comment)
                }
            }
        }
    }
}

internal fun candidateNumber(index: Int) = if (index < 0) "" else (index.toLong() + 1).toString()
