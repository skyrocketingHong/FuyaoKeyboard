/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.candidates

import android.view.Gravity
import android.widget.LinearLayout
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.utils.alpha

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

class CandidateItemUi internal constructor(
    override val ctx: Context, val theme: Theme,
    private val style: CandidateStyle = AppPrefs.getInstance().keyboard.candidateStyle(),
    compact: Boolean = false
) : Ui {

    private val text = view(::AutoScaleTextView) {
        scaleMode = AutoScaleTextView.Mode.Proportional
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, style.font.toFloat())
        applyKeyboardFont(KeyboardWeight.Regular) {
            typeface = Typeface.create(Typeface.SANS_SERIF, 450, false)
        }
        isSingleLine = true
        gravity = gravityCenter
        setTextColor(theme.candidateTextColor)
    }

    private val index = if (style.indexSize == 0) null else view(::AutoScaleTextView) {
        applyKeyboardFont()
        fontFeatureSettings = "tnum"
        if (compact) maxWidth = dp(22)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, style.indexSize.toFloat())
        setTextColor(theme.candidateTextColor.alpha(style.opacity))
        val shift = dp(style.offset)
        setPadding(0, maxOf(0, shift * 2), 0, maxOf(0, -shift * 2))
        gravity = Gravity.CENTER
        scaleMode = AutoScaleTextView.Mode.Proportional
    }

    override val root = view(::CustomGestureView) {
        minimumWidth = dp(44)
        setPaddingDp(CANDIDATE_GUTTER_DP, 0, CANDIDATE_GUTTER_DP, 0)

        /**
         * candidate long press feedback is handled by [ing.fuyaoskyrocket.keyboard.input.BaseInputView.showCandidateActionMenu]
         */
        longPressFeedbackEnabled = false

        // Keep the 44 dp hit target on the parent. The chip always wraps its own label,
        // even when the grid or a short single character leaves extra room in the slot.
        val labels = LinearLayout(ctx).apply {
            isDuplicateParentStateEnabled = true
            val radius = dp(style.radius.toFloat())
            val tint = when {
                !ThemeManager.prefs.blurKeyboard.getValue() -> theme.keyTextColor.alpha(.08f)
                theme.isDark -> 0x29ffffff
                else -> 0xd9ffffff.toInt()
            }
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed),
                    insetRadiusDrawable(0, ctx.dp(4), radius, theme.keyPressHighlightColor))
                addState(intArrayOf(android.R.attr.state_activated), insetRadiusDrawable(0, ctx.dp(4), radius, tint))
            }
            // InsetDrawable supplies its own padding when installed. Set text insets last.
            val side = if (compact) minOf(3, style.side) else style.side
            setPaddingDp(side, 0, side, 0)
            isBaselineAligned = false
            gravity = gravityCenter
            layoutDirection = android.view.View.LAYOUT_DIRECTION_LTR
            index?.let { addView(it, LinearLayout.LayoutParams(wrapContent, matchParent).apply {
                rightMargin = ctx.dp(style.gap)
            }) }
            addView(text, LinearLayout.LayoutParams(wrapContent, matchParent, 1f))
        }
        add(labels, lParams(wrapContent, matchParent) { gravity = gravityCenter })
    }

    fun updateCandidate(candidate: CandidateWord, absoluteIndex: Int) {
        root.isActivated = absoluteIndex == 0
        index?.text = style.format.format(absoluteIndex)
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
