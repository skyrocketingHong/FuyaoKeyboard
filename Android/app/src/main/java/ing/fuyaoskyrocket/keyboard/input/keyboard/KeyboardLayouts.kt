/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.content.Context
import android.content.res.Configuration
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef.Appearance.Variant
import ing.fuyaoskyrocket.keyboard.input.picker.PickerWindow

internal enum class LandscapeLayout(override val stringRes: Int) : ManagedPreferenceEnum {
    Full(R.string.landscape_full),
    Floating(R.string.landscape_floating),
    Split(R.string.landscape_split),
    SplitNumbers(R.string.landscape_split_numbers);

    val split get() = this == Split || this == SplitNumbers
}

internal fun Context.landscapeLayout(): LandscapeLayout =
    if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
        AppPrefs.getInstance().keyboard.landscapeLayout.getValue()
    else LandscapeLayout.Full

/** A normal row uses the entire width. A split row anchors its two hands at opposite edges. */
internal class KeyboardRow(
    val left: List<KeyDef>,
    val center: List<KeyDef> = emptyList(),
    val right: List<KeyDef> = emptyList(),
    // Fractions of one hand. The shorter left rows stop before the center of the screen.
    val leading: Float = 0f,
    val leftTrailing: Float = 0f
)

/** The keyboard owns the keys, their actions and their touch widths. Renderers only
 * receive the resulting rows. Orientation and user preferences are the layout inputs. */
internal object KeyboardLayouts {
    private val alphabet: List<List<KeyDef>> = listOf(
        listOf(
            AlphabetKey("Q", "1"),
            AlphabetKey("W", "2"),
            AlphabetKey("E", "3"),
            AlphabetKey("R", "4"),
            AlphabetKey("T", "5"),
            AlphabetKey("Y", "6"),
            AlphabetKey("U", "7"),
            AlphabetKey("I", "8"),
            AlphabetKey("O", "9"),
            AlphabetKey("P", "0")
        ),
        listOf(
            AlphabetKey("A", "`"),
            AlphabetKey("S", "/"),
            AlphabetKey("D", ":"),
            AlphabetKey("F", ";"),
            AlphabetKey("G", "("),
            AlphabetKey("H", ")"),
            AlphabetKey("J", "~"),
            AlphabetKey("K", "“"),
            AlphabetKey("L", "”")
        ),
        listOf(
            CapsKey(),
            AlphabetKey("Z", "@"),
            AlphabetKey("X", "."),
            AlphabetKey("C", "#"),
            AlphabetKey("V", "、"),
            AlphabetKey("B", "?"),
            AlphabetKey("N", "!"),
            AlphabetKey("M", "…"),
            BackspaceKey()
        ),
    )

    fun letters(behavior: LangSwitchBehavior, showLanguage: Boolean): List<List<KeyDef>> {
        val bottom = buildList {
            add(LayoutSwitchKey("123", NumberKeyboard.Name, .1f))
            add(TextPickerSwitchKey("#+=", PickerWindow.Key.Symbol, variant = Variant.Alternative))
            add(EmojiKey())
            add(SymbolKey(",", variant = Variant.Alternative))
            add(SpaceKey(if (showLanguage) .35f else .45f))
            if (showLanguage) add(LanguageKey(if (behavior == LangSwitchBehavior.ToggleActivate) "字" else null))
            add(ReturnKey(.15f))
        }
        return alphabet + listOf(bottom)
    }

    fun letterRows(behavior: LangSwitchBehavior, showLanguage: Boolean, layout: LandscapeLayout): List<KeyboardRow> {
        if (layout == LandscapeLayout.Full) return letters(behavior, showLanguage).map(::KeyboardRow)
        if (layout == LandscapeLayout.Floating) {
            val bottom = listOf(
                LayoutSwitchKey("123", NumberKeyboard.Name, .25f, holdForSymbols = true),
                SpaceKey(.5f), ReturnKey(.25f)
            )
            return alphabet.map(::KeyboardRow) + KeyboardRow(bottom)
        }

        // Split T/Y, G/H and V/B. Each thumb gets a space bar with the same gestures.
        // Both halves use six equal columns; the home row starts half a column in.
        val (top, home, lower) = alphabet
        val column = 1f / 6
        val hold = if (showLanguage) behavior else LangSwitchBehavior.ToggleActivate
        return listOf(
            KeyboardRow(top.take(5), centerDigits(0, layout), top.drop(5) + BackspaceKey(.1f),
                leftTrailing = column),
            KeyboardRow(home.take(5), centerDigits(1, layout), home.drop(5) + ReturnKey(),
                leading = column / 2, leftTrailing = column / 2),
            KeyboardRow(
                listOf(CapsKey(.1f)) + lower.subList(1, 5), centerDigits(2, layout),
                lower.subList(5, lower.lastIndex) + listOf(SymbolKey(","), SymbolKey("."), CapsKey(.1f)),
                leftTrailing = column
            ),
            KeyboardRow(
                listOf(LayoutSwitchKey(".?123", NumberKeyboard.Name, .1f, holdForSymbols = true),
                    EmojiKey(hold), VoiceKey(), SpaceKey(.3f)),
                centerDigits(3, layout),
                listOf(SpaceKey(.3f), LayoutSwitchKey(".?123", NumberKeyboard.Name, .15f, holdForSymbols = true),
                    HideKeyboardKey())
            )
        )
    }

    fun numbers(landscape: Boolean) = if (landscape) landscapeDigits else digits

    fun numberRows(landscape: Boolean, layout: LandscapeLayout): List<KeyboardRow> {
        // The compact floating panel uses the phone keypad rather than eight narrow columns.
        val rows = numbers(landscape && layout != LandscapeLayout.Floating)
        if (!landscape || !layout.split) return rows.map(::KeyboardRow)
        return rows.mapIndexed { index, row ->
            val left = row.dropLast(4)
            val symbols = row.takeLast(4)
            val center = centerDigits(index, layout)
            if (center.isEmpty()) KeyboardRow(left, right = symbols)
            else {
                // Move the existing digits, keeping the mode key, decimal and all operators.
                val controls = left.filterNot { it is NumPadKey && it.sym in 0xffb0..0xffb9 }
                KeyboardRow(controls + symbols.first(), center, symbols.drop(1))
            }
        }
    }

    private fun centerDigits(row: Int, layout: LandscapeLayout): List<KeyDef> {
        if (layout != LandscapeLayout.SplitNumbers) return emptyList()
        return if (row == 3) listOf(digit(0)) else List(3) { digit(row * 3 + it + 1) }
    }

    private val digits: List<List<KeyDef>> = listOf(
        listOf(
            NumPadKey("+", 0xffab, 20f, 0.15f, Variant.Alternative),
            NumPadKey("1", 0xffb1, 24f, 0f),
            NumPadKey("2", 0xffb2, 24f, 0f),
            NumPadKey("3", 0xffb3, 24f, 0f),
            NumPadKey("/", 0xffaf, 20f, 0.15f, Variant.Alternative),
        ),
        listOf(
            NumPadKey("-", 0xffad, 20f, 0.15f, Variant.Alternative),
            NumPadKey("4", 0xffb4, 24f, 0f),
            NumPadKey("5", 0xffb5, 24f, 0f),
            NumPadKey("6", 0xffb6, 24f, 0f),
            MiniSpaceKey()
        ),
        listOf(
            NumPadKey("*", 0xffaa, 20f, 0.15f, Variant.Alternative),
            NumPadKey("7", 0xffb7, 24f, 0f),
            NumPadKey("8", 0xffb8, 24f, 0f),
            NumPadKey("9", 0xffb9, 24f, 0f),
            BackspaceKey()
        ),
        listOf(
            LayoutSwitchKey("ABC", TextKeyboard.Name),
            NumPadKey(",", 0xffac, 20f, 0.1f, Variant.Alternative),
            LayoutSwitchKey("!?#", PickerWindow.Key.Symbol.name, 0.13333f, Variant.AltForeground),
            NumPadKey("0", 0xffb0, 24f, 0.23334f),
            NumPadKey("=", 0xffbd, 20f, 0.13333f, Variant.AltForeground),
            NumPadKey(".", 0xffae, 20f, 0.1f, Variant.Alternative),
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
    private val landscapeDigits: List<List<KeyDef>> = listOf(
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

internal data class TouchSlot(val width: Float, val insetLeft: Float = 0f, val insetRight: Float = 0f)

/** The optional extra hit area at either end does not stretch the visible key. */
internal fun touchSlots(row: List<KeyDef>, expand: Boolean): List<TouchSlot> {
    val width = row.sumOf { it.percentWidth.toDouble() }.toFloat()
    val extra = if (expand && row.size > 1 && row.none { it.percentWidth == 0f } && width < .9999f)
        (1f - width) / 2 else 0f
    return row.mapIndexed { index, key ->
        val left = if (index == 0) extra else 0f
        val right = if (index == row.lastIndex) extra else 0f
        val actual = key.percentWidth + left + right
        if (actual == 0f) TouchSlot(0f) else TouchSlot(actual, left / actual, right / actual)
    }
}
