// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.widget.PopupWindow
import androidx.core.view.allViews
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.input.KeyboardService
import ing.fuyaoskyrocket.keyboard.input.dialog.KeyboardMenuItem
import ing.fuyaoskyrocket.keyboard.input.dialog.showKeyboardMenu
import ing.fuyaoskyrocket.keyboard.input.picker.PickerWindow
import ing.fuyaoskyrocket.keyboard.profiles.isDigitSchema
import ing.fuyaoskyrocket.keyboard.lm.SpellingAdapter

/** Key groups are primary legends, independent of the skin's optional swipe hints. */
internal val phoneLetters = List(10) { digit ->
    ('a'..'z').filter { SpellingAdapter.digits(it.toString()) == digit.toString() }
        .joinToString("").uppercase()
}

internal class NineKeyFace(val digit: Int) : KeyDef.Appearance.Text(
    if (digit == 1) "’" else phoneLetters[digit], 18f, explicitBaseSize = true
)

private fun phoneKey(digit: Int) = KeyDef(
    NineKeyFace(digit),
    setOf(
        KeyDef.Behavior.Press(KeyAction.CharacterAction(if (digit == 1) "'" else digit.toString())),
        KeyDef.Behavior.LongPress(KeyAction.CommitAction(digit.toString()))
    ),
    percentWidth = .23f
)

/** Keep the three letter columns together, including when the two hands are separated. */
internal fun nineKeyRows(
    layout: LandscapeLayout, showLanguage: Boolean = true, behavior: LangSwitchBehavior = LangSwitchBehavior.ToggleActivate
): List<KeyboardRow> {
    val auxiliary = KeyDef.Appearance.Variant.Alternative
    val left = listOf(
        LayoutSwitchKey("123", NumberKeyboard.Name, .155f),
        SymbolKey(",", .155f, auxiliary),
        SymbolKey(".", .155f, auxiliary)
    )
    val right = listOf(
        BackspaceKey(.155f),
        TextPickerSwitchKey("#+=", PickerWindow.Key.Symbol, .155f, auxiliary),
        ReturnKey(.155f)
    )
    val rows = List(3) { row ->
        val letters = List(3) { phoneKey(row * 3 + it + 1) }
        if (layout.split) KeyboardRow(letters, right = listOf(left[row], right[row]))
        else KeyboardRow(listOf(left[row]) + letters + right[row])
    }
    val leading = buildList {
        add(EmojiKey())
        if (showLanguage) add(LanguageKey(if (behavior == LangSwitchBehavior.ToggleActivate) "字" else null))
        add(SymbolKey("0", .15f))
    }
    val trailing = listOf(SpaceKey(if (showLanguage) .5f else .6f), LayoutSwitchKey("ABC", TextKeyboard.Name, .15f))
    return rows + if (layout.split) KeyboardRow(leading, right = trailing) else KeyboardRow(leading + trailing)
}

internal val InputMethodEntry.acceptsDigitCode get() =
    schemaId == "native:pinyin" || schemaId == "native:t9" ||
        isDigitSchema(schemaId)

/** Tone spelling belongs to the decoder, irrespective of the language used for labels. */
internal fun InputMethodEntry.acceptsToneDigit(digit: Int): Boolean =
    digit in 1..6 && !ascii &&
        (method == "jyutping" || schemaId == "fuyao_jyutping" || schemaId == "jyut6ping3")

@SuppressLint("ViewConstructor")
internal class NineKeyKeyboard(
    context: Context, theme: Theme, private val service: KeyboardService? = null
) : BaseKeyboard(context, theme, with(AppPrefs.getInstance().keyboard) {
    nineKeyRows(context.landscapeLayout(), showLangSwitchKey.getValue(), langSwitchKeyBehavior.getValue())
}, mainKeyboard = true) {
    companion object {
        const val Name = "NineKey"
    }

    private var entry: InputMethodEntry? = null
    private var popup: PopupWindow? = null
    private val keys = allViews.filterIsInstance<TextKeyView>().toList()

    init {
        keys.forEach { key ->
            val face = key.def as? NineKeyFace ?: return@forEach
            val digit = face.digit.toString()
            key.contentDescription = "$digit ${face.displayText}"
            key.setOnLongClickListener {
                // Jyutping uses the digits 1–6 for tones; a literal digit is never a T9 selection.
                if (entry?.acceptsToneDigit(face.digit) == true)
                    onAction(KeyAction.CharacterAction(digit))
                else onAction(KeyAction.CommitAction(digit))
                true
            }
            if (face.digit == 1) return@forEach
            key.setOnClickListener {
                val active = entry ?: return@setOnClickListener
                if (service == null) return@setOnClickListener
                if (active.acceptsDigitCode) {
                    onAction(KeyAction.CharacterAction(digit))
                } else {
                    // Never feed a candidate number to an alphabetic Rime schema.
                    popup?.dismiss()
                    val choices = face.displayText.map { letter ->
                        KeyboardMenuItem(letter.toString()) {
                            if (entry == active && key.isShown)
                                onAction(KeyAction.CharacterAction(letter.lowercaseChar().toString()))
                        }
                    }
                    popup = service.showKeyboardMenu(key, choices) { if (popup === it) popup = null }
                }
            }
        }
    }

    override fun onInputMethodUpdate(ime: InputMethodEntry) {
        super.onInputMethodUpdate(ime)
        if (entry != ime) popup?.dismiss()
        entry = ime
        keys.forEach { key ->
            when (key.def.viewId) {
                R.id.button_space -> key.showSpaceLabel(ime)
                R.id.button_lang -> key.mainText.text = ime.languageMark()
            }
        }
    }

    override fun onReturnDrawableUpdate(returnDrawable: Int) {
        super.onReturnDrawableUpdate(returnDrawable)
        findViewById<ImageKeyView>(R.id.button_return).setIcon(returnDrawable)
    }

    override fun onDetach() {
        popup?.dismiss()
        entry = null
        super.onDetach()
    }
}
