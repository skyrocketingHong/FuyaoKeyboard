/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.candidates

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
    fontSize: Int = AppPrefs.getInstance().keyboard.softCandidateFontSize.getValue()
) : Ui {

    private val text = view(::AutoScaleTextView) {
        scaleMode = AutoScaleTextView.Mode.Proportional
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, fontSize.coerceIn(12, 28).toFloat())
        applyKeyboardFont(KeyboardWeight.Medium) {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        isSingleLine = true
        gravity = gravityCenter
        setTextColor(theme.candidateTextColor)
    }

    override val root = view(::CustomGestureView) {
        minimumWidth = dp(36)
        setPaddingDp(5, 0, 5, 0)
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed),
                insetRadiusDrawable(dp(2), dp(3), dp(12f), theme.keyPressHighlightColor))
        }

        /**
         * candidate long press feedback is handled by [ing.fuyaoskyrocket.keyboard.input.BaseInputView.showCandidateActionMenu]
         */
        longPressFeedbackEnabled = false

        add(text, lParams(wrapContent, matchParent) {
            gravity = gravityCenter
        })
    }

    fun updateCandidate(candidate: CandidateWord) {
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
