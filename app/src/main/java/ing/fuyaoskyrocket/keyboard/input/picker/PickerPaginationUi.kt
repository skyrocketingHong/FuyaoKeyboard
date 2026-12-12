/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.picker

import android.content.Context
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.utils.alpha
import splitties.views.backgroundColor
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view

class PickerPaginationUi(override val ctx: Context, val theme: Theme) : Ui {

    private val highlight = view(::View) {
        backgroundColor = theme.keyTextColor
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateIndicatorPosition() }
    }

    override val root = constraintLayout {
        backgroundColor = theme.keyTextColor.alpha(0.3f)
        isVisible = false
    }

    private var pageCount: Int = 0
    private var offset = 0f

    fun updatePageCount(value: Int) {
        if (pageCount == value) return
        root.isVisible = value > 1
        if (value <= 1) {
            // there will be only one page : remove highlight
            root.removeView(highlight)
        } else if (pageCount <= 1) {
            // incoming count > 1 but current count <= 1 : add highlight
            root.apply {
                add(highlight, lParams(matchConstraints, matchParent) {
                    centerVertically()
                    startOfParent()
                    matchConstraintPercentWidth = 1f / value
                })
            }
        } else {
            // both count >= 1 : update highlight width
            highlight.updateLayoutParams<ConstraintLayout.LayoutParams> {
                matchConstraintPercentWidth = 1f / value
            }
        }
        pageCount = value
        updateIndicatorPosition()
    }

    fun updateScrollProgress(current: Int, progress: Float) {
        offset = current + progress
        updateIndicatorPosition()
    }

    private fun updateIndicatorPosition() {
        if (pageCount <= 1) return
        val direction = if (root.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1 else 1
        highlight.translationX = direction * offset.coerceIn(0f, pageCount - 1f) * highlight.width
    }
}
