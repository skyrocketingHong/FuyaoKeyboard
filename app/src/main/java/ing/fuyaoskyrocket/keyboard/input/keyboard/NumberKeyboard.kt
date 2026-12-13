/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.picker.PickerWindow
import ing.fuyaoskyrocket.keyboard.input.popup.PopupAction

@SuppressLint("ViewConstructor")
class NumberKeyboard(
    context: Context,
    theme: Theme,
) : BaseKeyboard(
    context, theme,
    if (context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) LandscapeLayout else Layout,
    mainKeyboard = true
) {

    companion object {
        const val Name = "Number"

        val Layout: List<List<KeyDef>> = listOf(
            listOf(
                NumPadKey("+", 0xffab, 20f, 0.15f, KeyDef.Appearance.Variant.Alternative),
                NumPadKey("1", 0xffb1, 24f, 0f),
                NumPadKey("2", 0xffb2, 24f, 0f),
                NumPadKey("3", 0xffb3, 24f, 0f),
                NumPadKey("/", 0xffaf, 20f, 0.15f, KeyDef.Appearance.Variant.Alternative),
            ),
            listOf(
                NumPadKey("-", 0xffad, 20f, 0.15f, KeyDef.Appearance.Variant.Alternative),
                NumPadKey("4", 0xffb4, 24f, 0f),
                NumPadKey("5", 0xffb5, 24f, 0f),
                NumPadKey("6", 0xffb6, 24f, 0f),
                MiniSpaceKey()
            ),
            listOf(
                NumPadKey("*", 0xffaa, 20f, 0.15f, KeyDef.Appearance.Variant.Alternative),
                NumPadKey("7", 0xffb7, 24f, 0f),
                NumPadKey("8", 0xffb8, 24f, 0f),
                NumPadKey("9", 0xffb9, 24f, 0f),
                BackspaceKey()
            ),
            listOf(
                LayoutSwitchKey("ABC", TextKeyboard.Name),
                NumPadKey(",", 0xffac, 20f, 0.1f, KeyDef.Appearance.Variant.Alternative),
                LayoutSwitchKey("!?#", PickerWindow.Key.Symbol.name, 0.13333f, KeyDef.Appearance.Variant.AltForeground),
                NumPadKey("0", 0xffb0, 24f, 0.23334f),
                NumPadKey("=", 0xffbd, 20f, 0.13333f, KeyDef.Appearance.Variant.AltForeground),
                NumPadKey(".", 0xffae, 20f, 0.1f, KeyDef.Appearance.Variant.Alternative),
                ReturnKey()
            )
        )

        private const val modeWidth = 0.105f
        private const val digitWidth = 0.115f
        private const val symbolWidth = 0.1375f

        private fun digit(value: Int, width: Float = digitWidth) =
            NumPadKey(value.toString(), 0xffb0 + value, 20f, width)

        private fun symbol(value: String) = SymbolKey(value, symbolWidth, textSize = 18f, explicitBaseSize = true)

        // Digit pad on the left and punctuation on the right, as in FuyaoKey v2.
        internal val LandscapeLayout: List<List<KeyDef>> = listOf(
            listOf(
                LayoutSwitchKey("!?#", PickerWindow.Key.Symbol.name, modeWidth),
                digit(1), digit(2), digit(3), symbol("@"), symbol("#"), symbol("%"), symbol("&")
            ),
            listOf(
                BackspaceKey(modeWidth),
                digit(4), digit(5), digit(6), symbol("+"), symbol("-"), symbol("*"), symbol("/")
            ),
            listOf(
                ReturnKey(modeWidth),
                digit(7), digit(8), digit(9), symbol("("), symbol(")"), symbol("["), symbol("]")
            ),
            listOf(
                LayoutSwitchKey("ABC", TextKeyboard.Name, modeWidth),
                digit(0, 2 * digitWidth), NumPadKey(".", 0xffae, 18f, digitWidth),
                symbol(","), symbol("="), symbol("?"), MiniSpaceKey(symbolWidth)
            )
        )
    }

    val backspace: ImageKeyView by lazy { findViewById(R.id.button_backspace) }
    val space: ImageKeyView by lazy { findViewById(R.id.button_mini_space) }
    val `return`: ImageKeyView by lazy { findViewById(R.id.button_return) }

    override fun onReturnDrawableUpdate(returnDrawable: Int) {
        `return`.setIcon(returnDrawable)
    }

    override fun onPopupAction(action: PopupAction) {
        if (action !is PopupAction.PreviewAction && action !is PopupAction.PreviewUpdateAction) {
            super.onPopupAction(action)
        }
    }

}
