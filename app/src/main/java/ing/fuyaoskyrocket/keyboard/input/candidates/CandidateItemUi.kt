/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.candidates

import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import splitties.dimensions.dp
import ing.fuyaoskyrocket.keyboard.input.usesGboardControls
import ing.fuyaoskyrocket.keyboard.input.keyboard.insetRadiusDrawable
import android.graphics.drawable.StateListDrawable
import android.graphics.Typeface
import android.content.Context
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import ing.fuyaoskyrocket.keyboard.core.CandidateWord
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.AutoScaleTextView
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView
import ing.fuyaoskyrocket.keyboard.utils.pressHighlightDrawable
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.gravityCenter

class CandidateItemUi(override val ctx: Context, val theme: Theme) : Ui {

    private val text = view(::AutoScaleTextView) {
        scaleMode = AutoScaleTextView.Mode.Proportional
        textSize = if (theme.usesGboardControls) 18f else 20f
        applyKeyboardFont {
            if (theme.usesGboardControls) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        isSingleLine = true
        gravity = gravityCenter
        setTextColor(theme.candidateTextColor)
    }

    override val root = view(::CustomGestureView) {
        background = if (theme.usesGboardControls) StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed),
                insetRadiusDrawable(dp(2), dp(3), dp(12f), theme.keyPressHighlightColor))
        } else pressHighlightDrawable(theme.keyPressHighlightColor)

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
