/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.popup

import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.utils.ContinuousRoundRectDrawable
import android.util.TypedValue
import android.graphics.Typeface
import ing.fuyaoskyrocket.keyboard.input.usesGboardControls
import android.content.Context
import android.view.ViewOutlineProvider
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.AutoScaleTextView
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.gravityCenter

class PopupEntryUi(override val ctx: Context, theme: Theme, keyHeight: Int, radius: Float) : Ui {

    var lastShowTime = -1L

    val textView = view(::AutoScaleTextView) {
        applyKeyboardFont {
            if (theme.usesGboardControls) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        if (theme.usesGboardControls) {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 28f)
        } else textSize = 23f
        gravity = gravityCenter
        setTextColor(theme.popupTextColor)
    }

    override val root = constraintLayout {
        background = ContinuousRoundRectDrawable(theme.popupBackgroundColor, radius)
        outlineProvider = ViewOutlineProvider.BACKGROUND
        elevation = dp(if (theme.usesGboardControls) 4f else 2f)
        add(textView, lParams(matchParent, keyHeight) {
            topOfParent()
            centerHorizontally()
        })
    }

    fun setText(text: String) {
        textView.text = text
    }
}
