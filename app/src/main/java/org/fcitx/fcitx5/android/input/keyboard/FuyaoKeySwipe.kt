/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.CommitAction
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.FcitxKeyAction

/** FuyaoKey v2 uses Rime for character actions and commits symbol actions literally. */
internal class FuyaoKeySwipe(val up: KeyAction, val down: KeyAction) {
    fun action(totalY: Int): KeyAction? = when {
        totalY < 0 -> up
        totalY > 0 -> down
        else -> null
    }

    companion object {
        private val lowerSymbols = mapOf(
            "Q" to "\"", "W" to "\\", "E" to "|", "R" to "[", "T" to "]",
            "Y" to "{", "U" to "}", "I" to "<", "O" to ">", "P" to "¥",
            "A" to "$", "S" to "&", "D" to "*", "F" to "+", "G" to "=",
            "H" to "^", "J" to "%", "K" to "·", "L" to "_",
            "Z" to "—", "X" to "×", "B" to "÷", "N" to "±", "M" to "°"
        )

        fun forKey(def: KeyDef): FuyaoKeySwipe? = when (def) {
            is AlphabetKey -> {
                val up = if (def.character == "X") CommitAction(".") else FcitxKeyAction(def.punctuation)
                val down = when (def.character) {
                    "C" -> KeyAction.Copy
                    "V" -> KeyAction.Paste
                    else -> lowerSymbols[def.character]?.let(::CommitAction)
                }
                down?.let { FuyaoKeySwipe(up, it) }
            }
            is NumPadKey -> {
                val digit = def.sym - 0xffb0
                if (digit in 0..9) FuyaoKeySwipe(
                    FcitxKeyAction("零壹贰叁肆伍陆柒捌玖"[digit].toString()),
                    FcitxKeyAction(('０' + digit).toString())
                ) else null
            }
            is CommaKey -> FuyaoKeySwipe(CommitAction("。"), CommitAction("?"))
            is CapsKey -> FuyaoKeySwipe(KeyAction.Tab, KeyAction.Tab)
            else -> null
        }
    }
}

internal fun KeyAction.swipeLabel(context: Context): String = when (this) {
    is FcitxKeyAction -> act
    is CommitAction -> text
    KeyAction.Copy -> context.getString(android.R.string.copy)
    KeyAction.Paste -> context.getString(android.R.string.paste)
    KeyAction.Tab -> "⇥"
    else -> error("No swipe label for $this")
}
