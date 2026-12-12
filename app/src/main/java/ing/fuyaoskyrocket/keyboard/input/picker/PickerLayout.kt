/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.picker

import ing.fuyaoskyrocket.keyboard.input.usesGboardControls
import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.viewpager2.widget.ViewPager2
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.BackspaceKey
import ing.fuyaoskyrocket.keyboard.input.keyboard.BaseKeyboard
import ing.fuyaoskyrocket.keyboard.input.keyboard.ImageKeyView
import ing.fuyaoskyrocket.keyboard.input.keyboard.ImageLayoutSwitchKey
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef
import ing.fuyaoskyrocket.keyboard.input.keyboard.LayoutSwitchKey
import ing.fuyaoskyrocket.keyboard.input.keyboard.NumberKeyboard
import ing.fuyaoskyrocket.keyboard.input.keyboard.ReturnKey
import ing.fuyaoskyrocket.keyboard.input.keyboard.SpaceKey
import ing.fuyaoskyrocket.keyboard.input.keyboard.TextKeyboard
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.above
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import splitties.views.dsl.core.view

@SuppressLint("ViewConstructor")
class PickerLayout(context: Context, theme: Theme, showNumberPad: Boolean) :
    ConstraintLayout(context) {

    class Keyboard(context: Context, theme: Theme, showNumberPad: Boolean) : BaseKeyboard(
        context, theme, listOf(
            buildList {
                add(LayoutSwitchKey(context.getString(R.string.picker_letters), TextKeyboard.Name))
                if (showNumberPad) {
                    add(ImageLayoutSwitchKey(
                        R.drawable.ic_number_pad, NumberKeyboard.Name,
                        viewId = R.id.picker_number_pad_action
                    ))
                }
                add(PunctuationKey(","))
                add(SpaceKey())
                add(PunctuationKey("."))
                add(BackspaceKey())
                add(ReturnKey())
            }
        )
    ) {

        class PunctuationKey(symbol: String) : KeyDef(
            Appearance.Text(
                displayText = symbol,
                textSize = 23f,
                percentWidth = 0.1f,
                variant = Appearance.Variant.Alternative
            ),
            setOf(Behavior.Press(KeyAction.CharacterAction(symbol))),
            SymbolPickerPolicy.popup(symbol)?.let { arrayOf<Popup>(it) }
        )

        val `return`: ImageKeyView by lazy { findViewById(R.id.button_return) }

        init {
            findViewById<View>(R.id.picker_number_pad_action)?.contentDescription =
                context.getString(R.string.picker_number_pad)
            findViewById<View>(R.id.button_space).contentDescription =
                context.getString(R.string.picker_space)
            findViewById<View>(R.id.button_backspace).contentDescription =
                context.getString(R.string.backspace)
            findViewById<View>(R.id.button_return).contentDescription =
                context.getString(R.string.picker_enter)
        }

        override fun onReturnDrawableUpdate(returnDrawable: Int) {
            `return`.setIcon(returnDrawable)
        }
    }

    val embeddedKeyboard = Keyboard(context, theme, showNumberPad)

    val pager = view(::ViewPager2) { }

    val tabsUi = PickerTabsUi(context, theme)
    val modesUi = PickerTabsUi(context, theme, scrollable = false)

    val paginationUi = PickerPaginationUi(context, theme)

    init {
        add(pager, lParams {
            topOfParent()
            centerHorizontally()
            above(tabsUi.root)
        })
        add(tabsUi.root, lParams {
            below(pager)
            centerHorizontally()
            above(embeddedKeyboard)
            matchConstraintPercentHeight = 0.18f
        })
        add(embeddedKeyboard, lParams {
            below(tabsUi.root)
            centerHorizontally()
            bottomOfParent()
            matchConstraintPercentHeight = if (theme.usesGboardControls) 0.215f else 0.25f
        })
        add(paginationUi.root, lParams(matchConstraints, dp(2)) {
            centerHorizontally()
            below(pager, dp(-1))
        })
    }
}
