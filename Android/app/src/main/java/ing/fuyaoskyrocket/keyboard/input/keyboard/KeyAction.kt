/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.keyboard

import ing.fuyaoskyrocket.keyboard.core.KeyStates
import ing.fuyaoskyrocket.keyboard.core.KeySym
import ing.fuyaoskyrocket.keyboard.core.ScancodeMapping
import ing.fuyaoskyrocket.keyboard.input.picker.PickerWindow
import kotlin.math.roundToInt

sealed class KeyAction {

    data class CharacterAction(
        val act: String,
        val code: Int = ScancodeMapping.charToScancode(act[0]),
        val states: KeyStates = KeyStates.Virtual
    ) : KeyAction()

    data class SymAction(val sym: KeySym, val states: KeyStates = KeyStates.Virtual) : KeyAction()

    data class CommitAction(val text: String) : KeyAction()

    data class CapsAction(val lock: Boolean) : KeyAction()

    data object Copy : KeyAction()
    data object Paste : KeyAction()
    data object Tab : KeyAction()
    data object Enter : KeyAction()
    data object SecondCandidate : KeyAction()

    data object VoiceInput : KeyAction()
    data object HideKeyboard : KeyAction()
    class ShowLayouts(val view: android.view.View) : KeyAction()

    data object ToggleAscii : KeyAction()
    data object LangSwitchAction : KeyAction()

    data object ShowInputMethodPickerAction : KeyAction()

    data class LayoutSwitchAction(val act: String = "") : KeyAction()

    // One drag. Detach UI callbacks as soon as the touch ends, before any queued edit.
    internal class SwipeDelete(val byWord: Boolean) : KeyAction() {
        private var step = 0
        var limit = 0
            private set
        var preparing = false
            private set
        var refresh: (() -> Unit)? = null
        private var preview: ((Int) -> Unit)? = null
        var finish: ((Boolean) -> Unit)? = null

        fun prepare(onEnd: (Boolean) -> Unit) {
            preparing = true
            finish = onEnd
        }

        fun ready(count: Int, select: (Int) -> Unit) {
            if (finish == null) return
            preparing = false
            limit = count
            step = 0
            preview = select
            refresh?.invoke()
        }

        fun move(distance: Float, threshold: Float, spacing: Float): Boolean {
            val requested = if (distance < threshold) 0 else (distance / spacing).roundToInt().coerceAtLeast(1)
            val target = if (limit > 0) requested.coerceAtMost(limit) else requested
            if (target == step) return false
            step = target
            preview?.invoke(target)
            return preview != null
        }

        fun end(cancelled: Boolean) {
            val done = finish
            val abort = cancelled || preparing || step == 0
            finish = null
            preview = null
            limit = 0
            preparing = false
            if (cancelled) refresh?.invoke()
            refresh = null
            done?.invoke(abort)
        }
    }

    data class PickerSwitchAction(val key: PickerWindow.Key? = null) : KeyAction()

    data object SpaceLongPressAction : KeyAction()
    data class EndSpaceHold(val cancelled: Boolean) : KeyAction()
}
