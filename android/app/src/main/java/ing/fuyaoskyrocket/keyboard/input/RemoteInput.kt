/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.input

import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlag
import ing.fuyaoskyrocket.keyboard.core.CapabilityFlags
import ing.fuyaoskyrocket.keyboard.core.minus
import timber.log.Timber
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum

enum class RemoteInputMode(override val stringRes: Int) : ManagedPreferenceEnum {
    Automatic(R.string.remote_input_automatic),
    Always(R.string.remote_input_always),
    Disabled(R.string.disabled);

    fun appliesTo(editorPackage: String?) = when (this) {
        Automatic -> editorPackage == "com.netease.uuremote"
        Always -> true
        Disabled -> false
    }
}

internal fun CapabilityFlags.forRemoteInput() =
    CapabilityFlags(flags - CapabilityFlag.Preedit - CapabilityFlag.CommitStringWithCursor)

internal fun needsRemoteKeyEvents(inputType: Int, text: String): Boolean =
    inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_NULL &&
            text.length == 1 && text[0] in ' '..'~'

/**
 * TYPE_NULL editors can accept raw keyboard events. For text, always send an explicit
 * commit instead of relying on composing spans, cursor repositioning or a selection callback.
 */
internal fun InputConnection.commitRemoteText(inputType: Int, text: String, sensitive: Boolean): Boolean {
    val events = if (needsRemoteKeyEvents(inputType, text)) {
        try {
            KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray())
        } catch (_: KeyCharacterMap.UnavailableException) {
            null
        }
    } else null
    val useKeys = !events.isNullOrEmpty()
    val accepted = if (useKeys) {
        var sent = true
        // Send the corresponding key-up events even if a preceding event was declined.
        // A false return cannot rule out partial delivery, so never replay the text.
        for (event in events) {
            val flags = event.flags or KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
            if (!sendKeyEvent(KeyEvent.changeFlags(event, flags))) sent = false
        }
        sent
    } else {
        commitText(text, 1)
    }
    if (!sensitive) {
        Timber.i("RemoteInput: route=%s accepted=%s", if (useKeys) "keyEvent" else "commitText", accepted)
    }
    return accepted
}
