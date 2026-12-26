/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.keyboard

import ing.fuyaoskyrocket.keyboard.input.MiddleDot
import android.content.Context
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction.CommitAction
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyAction.CharacterAction

/** FuyaoKey v2 uses Rime for character actions and commits symbol actions literally. */
internal data class FuyaoKeySwipe(val up: KeyAction, val down: KeyAction? = null) {
    fun action(totalY: Int): KeyAction? = when {
        totalY < 0 -> up
        totalY > 0 -> down
        else -> null
    }

    companion object {
        // Resolve a flick from the original contact, including an UP with no intervening MOVE.
        fun direction(dx: Float, dy: Float, threshold: Float): Int = when {
            kotlin.math.abs(dy) < threshold || kotlin.math.abs(dx) >= kotlin.math.abs(dy) -> 0
            dy < 0 -> -1
            else -> 1
        }

        fun punctuation(text: String, profile: InputProfile = InputProfile.Simplified): FuyaoKeySwipe? = when (text) {
            "-" -> FuyaoKeySwipe(CommitAction("——"))
            ";" -> FuyaoKeySwipe(CharacterAction(":"))
            "；" -> FuyaoKeySwipe(CommitAction("："))
            "，" -> FuyaoKeySwipe(CommitAction("《"))
            "," -> FuyaoKeySwipe(CommitAction("。"), CommitAction("?"))
            "。" -> FuyaoKeySwipe(CommitAction("》"))
            "'" -> FuyaoKeySwipe(CharacterAction("\""))
            "‘" -> FuyaoKeySwipe(CommitAction("“"))
            "=" -> FuyaoKeySwipe(CharacterAction("+"))
            "【" -> FuyaoKeySwipe(CommitAction("「"))
            "】" -> FuyaoKeySwipe(CommitAction("」"))
            "+" -> FuyaoKeySwipe(CharacterAction("="))
            else -> null
        }?.localized(profile)

        private val lowerSymbols = mapOf(
            "Q" to "\"", "W" to "\\", "E" to "|", "R" to "[", "T" to "]",
            "Y" to "{", "U" to "}", "I" to "<", "O" to ">", "P" to "¥",
            "A" to "$", "S" to "&", "D" to "*", "F" to "+", "G" to "=",
            "H" to "^", "J" to "%", "K" to MiddleDot, "L" to "_",
            "Z" to "—", "X" to "×", "B" to "÷", "N" to "±", "M" to "°"
        )

        private val english = mapOf(
            "“" to "\"", "”" to "'", "、" to ",", "…" to "...", "。" to ".", "——" to "--",
            "《" to "<", "》" to ">", "：" to ":", "「" to "[", "」" to "]",
            "¥" to "$", MiddleDot to "`", "—" to "-", "×" to "*", "÷" to "/", "±" to "+/-", "°" to "~"
        )

        private fun KeyAction.inEnglish(): KeyAction {
            val text = when (this) {
                is CharacterAction -> act
                is CommitAction -> text
                else -> return this
            }
            return english[text]?.let(::CommitAction) ?: this
        }

        private fun FuyaoKeySwipe.localized(profile: InputProfile): FuyaoKeySwipe =
            if (profile == InputProfile.English) FuyaoKeySwipe(up.inEnglish(), down?.inEnglish()) else this

        fun forKey(def: KeyDef, profile: InputProfile = InputProfile.Simplified, enterIsLiteral: Boolean = false): FuyaoKeySwipe? =
            mapping(def, profile, enterIsLiteral)?.localized(profile)

        private fun mapping(def: KeyDef, profile: InputProfile, enterIsLiteral: Boolean): FuyaoKeySwipe? = when (def) {
            is AlphabetKey -> {
                val up = if (def.character == "X") CommitAction(".") else CharacterAction(def.punctuation)
                val down = when (def.character) {
                    "C" -> KeyAction.Copy
                    "V" -> KeyAction.Paste
                    else -> lowerSymbols[def.character]?.let(::CommitAction)
                }
                down?.let { FuyaoKeySwipe(up, it) }
            }
            is NumPadKey -> {
                val digit = def.sym - 0xffb0
                if (digit in 0..9 && profile == InputProfile.English) {
                    FuyaoKeySwipe(CommitAction(")!@#$%^&*("[digit].toString()))
                } else if (digit in 0..9) FuyaoKeySwipe(
                    CharacterAction("零壹贰叁肆伍陆柒捌玖"[digit].toString()),
                    CharacterAction(('０' + digit).toString())
                ) else punctuation((def.appearance as KeyDef.Appearance.Text).displayText)
            }
            is SymbolKey -> punctuation(def.symbol)
            is ReturnKey -> if (enterIsLiteral) null else FuyaoKeySwipe(KeyAction.Enter)
            is CapsKey -> FuyaoKeySwipe(KeyAction.Tab, KeyAction.Tab)
            else -> null
        }
    }
}

internal fun KeyAction.swipeLabel(context: Context): String = when (this) {
    is CharacterAction -> act
    is CommitAction -> text
    KeyAction.Copy -> context.getString(android.R.string.copy)
    KeyAction.Paste -> context.getString(android.R.string.paste)
    KeyAction.Tab -> "⇥"
    KeyAction.Enter -> "↵"
    else -> error("No swipe label for $this")
}
