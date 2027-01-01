/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.bar.ui

import android.content.Context
import android.view.View
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import splitties.dimensions.dp
import android.view.Gravity
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.LinearLayout
import ing.fuyaoskyrocket.keyboard.utils.alpha
import kotlin.math.roundToInt
import splitties.views.dsl.core.Ui

class CandidateUi(
    override val ctx: Context, theme: Theme, private val horizontalView: View?,
    private val inset: Int = AppPrefs.getInstance().keyboard.candidateInset.getValue()
) : Ui {
    val expandButton = ToolButton(ctx, R.drawable.ic_ms_expand_more, theme).apply {
        if (horizontalView != null) id = R.id.expand_candidate_btn
        visibility = View.INVISIBLE
    }

    internal var drag: PanelDrag? = null
    internal var splitHand = 0
        set(value) {
            if (field == value) return
            field = value
            root.requestLayout()
        }
    private val content = FrameLayout(ctx).apply { horizontalView?.let { addView(it) } }

    private var tabs: View? = null

    fun showTabs(view: View) {
        tabs = view
        content.addView(view, FrameLayout.LayoutParams(-1, -1).apply { setMargins(ctx.dp(4), ctx.dp(2), ctx.dp(6), ctx.dp(2)) })
    }

    fun revealTabs(progress: Float): Float {
        val amount = (progress * 3).coerceIn(0f, 1f)
        horizontalView?.alpha = 1f - amount
        horizontalView?.visibility = if (amount == 1f) View.INVISIBLE else View.VISIBLE
        tabs?.alpha = if (horizontalView == null) 1f else amount
        return amount
    }

    fun removeTabs() {
        tabs?.let(content::removeView)
        tabs = null
        revealTabs(0f)
    }

    override val root: LinearLayout = object : LinearLayout(ctx) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val hand = splitHand.coerceIn(0, width / 2)
            val side = barSideInset(if (hand == 0) width else hand, dp(inset.coerceIn(0, 72)), dp(104))
            // Keep the strip in the leading hand and the expand button at the inner edge of the other.
            val gap = if (hand == 0) 0 else width - 2 * hand
            val trailing = if (hand == 0) side else (hand - dp(44) - getChildAt(1).layoutParams.width).coerceAtLeast(0)
            setPaddingRelative(side, 0, trailing, 0)
            val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
            (content.layoutParams as LayoutParams).apply {
                leftMargin = if (rtl) gap else 0
                rightMargin = gap - leftMargin
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean =
            drag?.dispatch(event) { super.dispatchTouchEvent(it) } ?: super.dispatchTouchEvent(event)
    }.apply {
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        addView(content, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        addView(View(ctx).apply { setBackgroundColor(theme.dividerColor.alpha(.32f)) },
            maxOf(1, dp(.75f).roundToInt()), dp(18))
        addView(expandButton, dp(44), LinearLayout.LayoutParams.MATCH_PARENT)
    }
}
