/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import androidx.annotation.Keep
import androidx.core.view.allViews
import androidx.core.view.updateLayoutParams
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry
import ing.fuyaoskyrocket.keyboard.core.KeyState
import ing.fuyaoskyrocket.keyboard.core.KeyStates
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardSkin
import ing.fuyaoskyrocket.keyboard.input.picker.PickerWindow
import ing.fuyaoskyrocket.keyboard.input.popup.PopupAction

@SuppressLint("ViewConstructor")
class TextKeyboard(
    context: Context,
    theme: Theme
) : BaseKeyboard(context, theme, layoutFor(theme.keyboardSkin, AppPrefs.getInstance().keyboard.langSwitchKeyBehavior.getValue()), mainKeyboard = true) {

    enum class CapsState { None, Once, Lock }

    companion object {
        const val Name = "Text"

        val Layout: List<List<KeyDef>> = listOf(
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
            listOf(
                LayoutSwitchKey("?123", NumberKeyboard.Name),
                CommaKey(0.1f, KeyDef.Appearance.Variant.Alternative),
                SymbolKey(".", 0.1f, KeyDef.Appearance.Variant.Alternative),
                SpaceKey(),
                LanguageKey(),
                ReturnKey()
            )
        )

        // Gboard 0x7f0e04fa has seven slots. Space takes the language slot when it is hidden.
        private val MaterialLayout = Layout.dropLast(1) + listOf(
            listOf(
                LayoutSwitchKey("?123", NumberKeyboard.Name),
                SymbolKey(",", variant = KeyDef.Appearance.Variant.Alternative),
                EmojiKey(),
                SymbolKey(".", variant = KeyDef.Appearance.Variant.Alternative),
                SpaceKey(),
                LanguageKey(),
                ReturnKey()
            )
        )

        // Keep the outer 15% touch targets. Their faces leave extra space next to Z and M.
        internal val AppleLayout = Layout.dropLast(1) + listOf(
            listOf(
                LayoutSwitchKey("123", NumberKeyboard.Name, .1f),
                TextPickerSwitchKey("#+=", PickerWindow.Key.Symbol, variant = KeyDef.Appearance.Variant.Alternative),
                EmojiKey(),
                SymbolKey(",", variant = KeyDef.Appearance.Variant.Alternative),
                SpaceKey(appleSpaceWidth(true)),
                LanguageKey(),
                ReturnKey(.2f)
            )
        )

        internal fun layoutFor(skin: KeyboardSkin, behavior: LangSwitchBehavior): List<List<KeyDef>> {
            val rows = when (skin) {
                KeyboardSkin.Classic -> Layout
                KeyboardSkin.Material -> MaterialLayout
                KeyboardSkin.Apple -> AppleLayout
            }
            if (behavior == LangSwitchBehavior.ToggleActivate) return rows
            return rows.dropLast(1) + listOf(rows.last().map { if (it is LanguageKey) LanguageKey(null) else it })
        }
    }

    val caps: ImageKeyView by lazy { findViewById(R.id.button_caps) }
    val backspace: ImageKeyView by lazy { findViewById(R.id.button_backspace) }
    private val lang: KeyView by lazy { findViewById(R.id.button_lang) }
    val space: TextKeyView by lazy { findViewById(R.id.button_space) }
    val `return`: ImageKeyView by lazy { findViewById(R.id.button_return) }

    private val showLangSwitchKey = AppPrefs.getInstance().keyboard.showLangSwitchKey

    @Keep
    private val showLangSwitchKeyListener = ManagedPreference.OnChangeListener<Boolean> { _, v ->
        updateLangSwitchKey(v)
    }

    private val keepLettersUppercase by AppPrefs.getInstance().keyboard.keepLettersUppercase

    init {
        updateLangSwitchKey(showLangSwitchKey.getValue())
        showLangSwitchKey.registerOnChangeListener(showLangSwitchKeyListener)
    }

    private val textKeys: List<TextKeyView> by lazy {
        allViews.filterIsInstance(TextKeyView::class.java).toList()
    }

    private var capsState: CapsState = CapsState.None

    private fun transformAlphabet(c: String): String {
        return when (capsState) {
            CapsState.None -> c.lowercase()
            else -> c.uppercase()
        }
    }

    override fun onAction(action: KeyAction, source: KeyActionListener.Source) {
        var transformed = action
        when (action) {
            is KeyAction.CharacterAction -> when (source) {
                KeyActionListener.Source.Keyboard -> {
                    when (capsState) {
                        CapsState.None -> {
                            transformed = action.copy(act = action.act.lowercase())
                        }
                        CapsState.Once -> {
                            transformed = action.copy(
                                act = action.act.uppercase(),
                                states = KeyStates(KeyState.Virtual, KeyState.Shift)
                            )
                            switchCapsState()
                        }
                        CapsState.Lock -> {
                            transformed = action.copy(
                                act = action.act.uppercase(),
                                states = KeyStates(KeyState.Virtual, KeyState.CapsLock)
                            )
                        }
                    }
                }
                KeyActionListener.Source.Popup -> {
                    if (capsState == CapsState.Once) {
                        switchCapsState()
                    }
                }
            }
            is KeyAction.CapsAction -> switchCapsState(action.lock)
            else -> {}
        }
        super.onAction(transformed, source)
    }

    override fun onAttach() {
        capsState = CapsState.None
        updateCapsButtonIcon()
        updateAlphabetKeys()
    }

    override fun onReturnDrawableUpdate(returnDrawable: Int) {
        `return`.setIcon(returnDrawable)
    }

    override fun onInputMethodUpdate(ime: InputMethodEntry) {
        space.mainText.text = when {
            ime.ascii -> "En"
            theme.keyboardSkin == KeyboardSkin.Apple -> ime.profile().mark
            ime.schemaName.isBlank() -> ime.displayName
            theme.keyboardSkin == KeyboardSkin.Classic -> "${ime.displayName} (${ime.schemaName})"
            else -> ime.schemaName
        }
        (lang as? TextKeyView)?.mainText?.text = when {
            ime.ascii -> "En"
            ime.profile() == InputProfile.Japanese -> "あ"
            ime.profile() == InputProfile.Cantonese -> "粵"
            else -> "字"
        }
        if (theme.keyboardSkin != KeyboardSkin.Apple) {
            textKeys.firstOrNull { (it.def as? KeyDef.Appearance.Text)?.displayText == "." }
                ?.mainText?.text = if (ime.ascii) "." else "。"
        }
        if (capsState != CapsState.None) {
            switchCapsState()
        }
    }

    private fun transformPopupPreview(c: String): String {
        if (c.length != 1) return c
        if (c[0].isLetter()) return transformAlphabet(c)
        return c
    }

    override fun onPopupAction(action: PopupAction) {
        val newAction = when (action) {
            is PopupAction.PreviewAction -> action.copy(content = transformPopupPreview(action.content))
            is PopupAction.PreviewUpdateAction -> action.copy(content = transformPopupPreview(action.content))
            is PopupAction.ShowKeyboardAction -> {
                when (action.keyboard) {
                    is KeyDef.Popup.Keyboard.Preset -> {
                        val label = action.keyboard.label
                        if (label.length == 1 && label[0].isLetter())
                            action.copy(
                                keyboard = action.keyboard.copy(label = transformAlphabet(label))
                            )
                        else action
                    }
                    is KeyDef.Popup.Keyboard.Explicit -> action
                }
            }
            else -> action
        }
        super.onPopupAction(newAction)
    }

    private fun switchCapsState(lock: Boolean = false) {
        capsState =
            if (lock) {
                when (capsState) {
                    CapsState.Lock -> CapsState.None
                    else -> CapsState.Lock
                }
            } else {
                when (capsState) {
                    CapsState.None -> CapsState.Once
                    else -> CapsState.None
                }
            }
        updateCapsButtonIcon()
        updateAlphabetKeys()
    }

    private fun updateCapsButtonIcon() {
        caps.isActivated = capsState != CapsState.None
        caps.setIcon(when (capsState) {
            CapsState.None -> R.drawable.ic_capslock_none
            CapsState.Once -> R.drawable.ic_capslock_once
            CapsState.Lock -> R.drawable.ic_capslock_lock
        })
    }

    private fun updateLangSwitchKey(visible: Boolean) {
        lang.visibility = if (visible) View.VISIBLE else View.GONE
        if (theme.keyboardSkin == KeyboardSkin.Apple) {
            space.updateLayoutParams<LayoutParams> {
                matchConstraintPercentWidth = appleSpaceWidth(visible)
            }
        }
    }

    private fun updateAlphabetKeys() {
        textKeys.forEach {
            if (it.def !is KeyDef.Appearance.AltText) return
            it.mainText.text = it.def.displayText.let { str ->
                if (str.length != 1 || !str[0].isLetter()) return@forEach
                if (keepLettersUppercase) str.uppercase() else transformAlphabet(str)
            }
        }
    }
}
