/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2023 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.core

import android.view.inputmethod.InputMethodSubtype
import android.view.inputmethod.InputMethodSubtype.InputMethodSubtypeBuilder
import ing.fuyaoskyrocket.keyboard.utils.InputMethodUtil
import ing.fuyaoskyrocket.keyboard.utils.appContext
import ing.fuyaoskyrocket.keyboard.utils.inputMethodManager
import timber.log.Timber

object SubtypeManager {

    private const val MODE_KEYBOARD = "keyboard"

    // Registration runs on the input job queue, while callbacks read from the main thread.
    @Volatile private var knownSubtypes: Map<String, InputMethodSubtype> = emptyMap()

    fun subtypeOf(inputMethod: String): InputMethodSubtype? {
        return knownSubtypes[inputMethod]
    }

    fun inputMethodOf(subtype: InputMethodSubtype): String {
        return subtype.extraValue.ifEmpty { "rime" }
    }

    @Suppress("DEPRECATION")
    fun syncWith(inputMethods: Array<InputMethodEntry>) {
        knownSubtypes = try {
            val modes = inputMethods.associate { im ->
                im.uniqueName to InputMethodSubtypeBuilder()
                    .setSubtypeId(im.uniqueName.hashCode())
                    .setSubtypeExtraValue(im.uniqueName)
                    .setSubtypeNameOverride(im.displayName)
                    .setSubtypeMode(MODE_KEYBOARD)
                    .setIsAsciiCapable(im.ascii)
                    .build()
            }
            val imm = appContext.inputMethodManager
            val id = InputMethodUtil.componentName
            // Dynamic subtypes must be registered before they can be enabled.
            imm.setAdditionalInputMethodSubtypes(id, modes.values.toTypedArray())
            imm.setExplicitlyEnabledInputMethodSubtypes(id, modes.values.map { it.hashCode() }.toIntArray())
            modes
        } catch (e: RuntimeException) {
            // Some vendor services reject dynamic subtypes. Keep the local Rime mode usable.
            Timber.w(e, "System subtype registration unavailable")
            emptyMap()
        }
    }
}
