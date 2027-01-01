/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.graphics.Typeface
import androidx.annotation.DrawableRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.KeySymMapping
import ing.fuyaoskyrocket.keyboard.core.KeyState
import ing.fuyaoskyrocket.keyboard.core.KeyStates
import ing.fuyaoskyrocket.keyboard.core.KeySym
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef.Appearance.Border
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef.Appearance.Variant
import ing.fuyaoskyrocket.keyboard.input.picker.PickerWindow

val NumLockState = KeyStates(KeyState.NumLock, KeyState.Virtual)

class SymbolKey(
    val symbol: String,
    percentWidth: Float = 0.1f,
    variant: Variant = Variant.Normal,
    popup: Array<Popup>? = null,
    textSize: Float = 23f,
    explicitBaseSize: Boolean = false
) : KeyDef(
    Appearance.Text(
        displayText = symbol,
        textSize = textSize,
        explicitBaseSize = explicitBaseSize,
        variant = variant
    ),
    setOf(
        Behavior.Press(KeyAction.CharacterAction(symbol))
    ),
    popup ?: arrayOf(
        Popup.Preview(symbol),
        Popup.Keyboard.Preset(symbol)
    ),
    percentWidth = percentWidth
)

class AlphabetKey(
    val character: String,
    val punctuation: String,
    variant: Variant = Variant.Normal,
    popup: Array<Popup>? = null
) : KeyDef(
    Appearance.AltText(
        displayText = character,
        altText = punctuation,
        textSize = 23f,
        variant = variant
    ),
    setOf(
        Behavior.Press(KeyAction.CharacterAction(character)),
        Behavior.Swipe(KeyAction.CharacterAction(punctuation))
    ),
    popup ?: arrayOf(
        Popup.AltPreview(character, punctuation),
        Popup.Keyboard.Preset(character)
    )
)

class AlphabetDigitKey(
    val character: String,
    altText: String,
    val sym: Int,
    popup: Array<Popup>? = null
) : KeyDef(
    Appearance.AltText(
        displayText = character,
        altText = altText,
        textSize = 23f
    ),
    setOf(
        Behavior.Press(KeyAction.CharacterAction(character)),
        Behavior.Swipe(KeyAction.SymAction(KeySym(sym), NumLockState))
    ),
    popup ?: arrayOf(
        Popup.AltPreview(character, altText),
        Popup.Keyboard.Preset(character)
    )
) {
    constructor(
        char: String,
        digit: Int,
        popup: Array<Popup>? = null
    ) : this(
        char,
        digit.toString(),
        KeySymMapping.KeySym_KP_0 + digit,
        popup
    )
}

class CapsKey(percentWidth: Float = 0.15f) : KeyDef(
    Appearance.Image(
        src = R.drawable.ic_ms_shift,
        viewId = R.id.button_caps,
        variant = Variant.Alternative
    ),
    setOf(
        Behavior.Press(KeyAction.CapsAction(false)),
        Behavior.LongPress(KeyAction.CapsAction(true)),
        Behavior.DoubleTap(KeyAction.CapsAction(true))
    ),
    percentWidth = percentWidth
)

class LayoutSwitchKey(
    displayText: String,
    val to: String = "",
    percentWidth: Float = 0.15f,
    variant: Variant = Variant.Alternative,
    val holdForSymbols: Boolean = false
) : KeyDef(
    Appearance.Text(
        displayText,
        textSize = 16f,
        textStyle = Typeface.BOLD,
        variant = variant
    ),
    buildSet {
        add(Behavior.Press(KeyAction.LayoutSwitchAction(to)))
        if (holdForSymbols) add(Behavior.LongPress(KeyAction.PickerSwitchAction(PickerWindow.Key.Symbol)))
    },
    percentWidth = percentWidth
)

class BackspaceKey(
    percentWidth: Float = 0.15f,
    variant: Variant = Variant.Alternative
) : KeyDef(
    Appearance.Image(
        src = R.drawable.ic_ms_backspace,
        variant = variant,
        viewId = R.id.button_backspace
    ),
    setOf(
        Behavior.Press(KeyAction.SymAction(KeySym(KeySymMapping.KeySym_BackSpace))),
        Behavior.Repeat(KeyAction.SymAction(KeySym(KeySymMapping.KeySym_BackSpace)))
    ),
    percentWidth = percentWidth
)

class EmojiKey(val hold: LangSwitchBehavior = LangSwitchBehavior.ToggleActivate) : KeyDef(
    Appearance.Image(R.drawable.ic_ms_emoji_emotions, viewId = R.id.button_emoji),
    setOf(
        Behavior.Press(KeyAction.PickerSwitchAction(PickerWindow.Key.Emoji)),
        Behavior.LongPress(if (hold == LangSwitchBehavior.ToggleActivate) KeyAction.ToggleAscii else KeyAction.LangSwitchAction)
    )
)

internal class VoiceKey : KeyDef(
    Appearance.Image(R.drawable.ic_ms_mic, viewId = R.id.button_voice),
    setOf(Behavior.Press(KeyAction.VoiceInput))
)

internal class HideKeyboardKey : KeyDef(
    Appearance.Image(R.drawable.ic_ms_keyboard_hide, variant = Variant.Alternative),
    setOf(Behavior.Press(KeyAction.HideKeyboard)),
    percentWidth = .15f
)

class LanguageKey(label: String? = "字") : KeyDef(
    if (label != null) Appearance.Text(
        displayText = label,
        textSize = 16f,
        textStyle = Typeface.BOLD,
        variant = Variant.Alternative,
        viewId = R.id.button_lang
    ) else Appearance.Image(
        src = R.drawable.ic_ms_language,
        variant = Variant.AltForeground,
        viewId = R.id.button_lang
    ),
    setOf(
        Behavior.Press(if (label == null) KeyAction.LangSwitchAction else KeyAction.ToggleAscii),
        Behavior.LongPress(KeyAction.ShowInputMethodPickerAction)
    )
)

class SpaceKey(percentWidth: Float = 0f) : KeyDef(
    Appearance.Text(
        displayText = " ",
        textSize = 13f,
        border = Border.Special,
        viewId = R.id.button_space
    ),
    setOf(
        Behavior.Press(KeyAction.SymAction(KeySym(KeySymMapping.KeySym_space))),
        Behavior.LongPress(KeyAction.SpaceLongPressAction)
    ),
    percentWidth = percentWidth
)

class ReturnKey(percentWidth: Float = 0.15f) : KeyDef(
    Appearance.Image(
        src = R.drawable.ic_ms_keyboard_return,
        variant = Variant.Accent,
        border = Border.Special,
        viewId = R.id.button_return
    ),
    setOf(
        Behavior.Press(KeyAction.SymAction(KeySym(KeySymMapping.KeySym_Return)))
    ),
    arrayOf(
        Popup.Menu(
            arrayOf(
                Popup.Menu.Item(
                    R.string.picker_emoji, R.drawable.ic_ms_emoji_emotions, KeyAction.PickerSwitchAction()
                )
            )
        )
    ),
    percentWidth = percentWidth
)

class ImageLayoutSwitchKey(
    @DrawableRes
    icon: Int,
    to: String,
    percentWidth: Float = 0.1f,
    variant: Variant = Variant.AltForeground,
    viewId: Int = -1
) : KeyDef(
    Appearance.Image(
        src = icon,
        variant = variant,
        viewId = viewId
    ),
    setOf(
        Behavior.Press(KeyAction.LayoutSwitchAction(to))
    ),
    percentWidth = percentWidth
)

class ImagePickerSwitchKey(
    @DrawableRes
    icon: Int,
    to: PickerWindow.Key,
    percentWidth: Float = 0.1f,
    variant: Variant = Variant.AltForeground,
    viewId: Int = -1
) : KeyDef(
    Appearance.Image(
        src = icon,
        variant = variant,
        viewId = viewId
    ),
    setOf(
        Behavior.Press(KeyAction.PickerSwitchAction(to))
    ),
    percentWidth = percentWidth
)

class TextPickerSwitchKey(
    text: String,
    to: PickerWindow.Key,
    percentWidth: Float = 0.1f,
    variant: Variant = Variant.AltForeground,
    viewId: Int = -1
) : KeyDef(
    Appearance.Text(
        displayText = text,
        textSize = 16f,
        variant = variant,
        viewId = viewId,
        textStyle = Typeface.BOLD
    ),
    setOf(
        Behavior.Press(KeyAction.PickerSwitchAction(to))
    ),
    percentWidth = percentWidth
)

class MiniSpaceKey(percentWidth: Float = 0.15f) : KeyDef(
    Appearance.Image(
        src = R.drawable.ic_ms_space_bar,
        variant = Variant.Alternative,
        viewId = R.id.button_mini_space
    ),
    setOf(
        Behavior.Press(KeyAction.SymAction(KeySym(KeySymMapping.KeySym_space)))
    ),
    percentWidth = percentWidth
)

class NumPadKey(
    displayText: String,
    val sym: Int,
    textSize: Float = 16f,
    percentWidth: Float = 0.1f,
    variant: Variant = Variant.Normal
) : KeyDef(
    Appearance.Text(
        displayText,
        textSize = textSize,
        explicitBaseSize = true,
        variant = variant
    ),
    setOf(
        Behavior.Press(KeyAction.SymAction(KeySym(sym), NumLockState))
    ),
    arrayOf(Popup.Keyboard.Preset(displayText)),
    percentWidth = percentWidth
)
