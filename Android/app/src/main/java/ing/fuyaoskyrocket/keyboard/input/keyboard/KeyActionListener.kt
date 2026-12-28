/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.keyboard

fun interface KeyActionListener {

    sealed interface Source {
        data object Keyboard : Source
        data object Popup : Source
        // Valid only during synchronous gesture dispatch. Do not retain the key view in a job.
        class Repeat internal constructor(internal val view: CustomGestureView) : Source
        class Tap internal constructor(internal val view: CustomGestureView, internal val expanded: Boolean) : Source
    }

    fun onKeyAction(action: KeyAction, source: Source)
}
