/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.status

import android.content.Context
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.OvalShape
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.AutoScaleTextView
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.KeyboardWeight
import ing.fuyaoskyrocket.keyboard.input.keyboard.CustomGestureView
import ing.fuyaoskyrocket.keyboard.input.keyboard.GlassRole
import ing.fuyaoskyrocket.keyboard.input.keyboard.frostedSurface
import splitties.dimensions.dp
import splitties.resources.drawable
import splitties.views.dsl.constraintlayout.above
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerOn
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.view
import splitties.views.gravityCenter
import splitties.views.imageDrawable

class StatusAreaEntryUi(override val ctx: Context, private val theme: Theme) : Ui {

    private val bkgDrawable = ShapeDrawable(OvalShape())

    val bkg = frameLayout {
        background = bkgDrawable
    }

    val icon = imageView {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
    }

    val textIcon = view(::AutoScaleTextView) {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
        applyKeyboardFont(KeyboardWeight.Title, skinWeight = 600)
        scaleMode = AutoScaleTextView.Mode.Proportional
        gravity = gravityCenter
    }

    val label = textView {
        applyKeyboardFont()
        textSize = 12f
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        gravity = gravityCenter
        setTextColor(theme.keyTextColor)
    }

    override val root = object : CustomGestureView(ctx) {
        val content = constraintLayout {
            add(bkg, lParams(dp(48), dp(48)) {
                topOfParent(dp(4))
                centerHorizontally()
                above(label)
            })
            add(icon, lParams(dp(24), dp(24)) {
                centerOn(bkg)
            })
            add(textIcon, lParams(dp(38), dp(38)) {
                centerOn(bkg)
            })
            add(label, lParams(matchParent, ViewGroup.LayoutParams.WRAP_CONTENT) {
                below(bkg, dp(6))
                centerHorizontally()
            })
        }

        init {
            foreground = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed),
                    ing.fuyaoskyrocket.keyboard.input.keyboard.insetRadiusDrawable(dp(2), dp(2), dp(14f), theme.keyPressHighlightColor))
            }
            content.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            add(content, lParams(matchParent, matchParent))
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(96))
        }
    }

    fun setEntry(entry: StatusAreaEntry) {
        val contentColor =
            if (entry.active) theme.genericActiveForegroundColor else theme.keyTextColor
        if (entry.icon != 0) {
            icon.visibility = View.VISIBLE
            textIcon.visibility = View.GONE
            icon.imageDrawable = ctx.drawable(entry.icon)!!.mutate().apply {
                setTint(contentColor)
            }
        } else {
            icon.visibility = View.GONE
            textIcon.visibility = View.VISIBLE
            textIcon.text = (entry as? StatusAreaEntry.RimeEngine)?.action?.icon
                ?.takeIf { it.isNotBlank() } ?: entry.label
            textIcon.setTextColor(contentColor)
        }
        // An idle entry is a letter key, so it shares the frosted fill the keycaps use.
        bkgDrawable.paint.color =
            if (entry.active) theme.genericActiveBackgroundColor
            else theme.frostedSurface(theme.keyBackgroundColor, GlassRole.Letter)
        bkg.invalidate()
        label.text = entry.label
        root.isSelected = entry.active
        root.contentDescription = entry.label
    }
}
