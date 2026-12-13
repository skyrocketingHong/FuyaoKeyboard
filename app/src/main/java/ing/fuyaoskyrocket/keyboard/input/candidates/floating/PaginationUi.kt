/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.candidates.floating

import android.content.Context
import android.content.res.ColorStateList
import android.widget.ImageView
import androidx.annotation.DrawableRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.utils.styledFloat
import splitties.dimensions.dp
import splitties.resources.drawable
import splitties.views.dsl.constraintlayout.before
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.imageDrawable

class PaginationUi(override val ctx: Context, val theme: Theme) : Ui {

    private fun createIcon(@DrawableRes icon: Int) = imageView {
        imageTintList = ColorStateList.valueOf(theme.keyTextColor)
        imageDrawable = drawable(icon)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        isClickable = true
    }

    val prevIcon = createIcon(R.drawable.ic_baseline_arrow_prev_24)
    val nextIcon = createIcon(R.drawable.ic_baseline_arrow_next_24)

    private val disabledAlpha = styledFloat(android.R.attr.disabledAlpha)

    override val root = constraintLayout {
        val w = dp(32)
        val h = dp(36)
        add(nextIcon, lParams(w, h) {
            centerVertically()
            endOfParent()
        })
        add(prevIcon, lParams(w, h) {
            centerVertically()
            before(nextIcon)
        })
    }

    fun update(data: RimeEvent.PagedCandidateEvent.Data) {
        prevIcon.isEnabled = data.hasPrev
        nextIcon.isEnabled = data.hasNext
        prevIcon.alpha = if (data.hasPrev) 1f else disabledAlpha
        nextIcon.alpha = if (data.hasNext) 1f else disabledAlpha
    }
}
