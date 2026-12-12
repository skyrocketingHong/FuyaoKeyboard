/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.utils

import android.view.inputmethod.InputMethodInfo
import android.view.inputmethod.InputMethodSubtype

fun InputMethodInfo.firstVoiceSubtype(): InputMethodSubtype? {
    for (index in 0 until subtypeCount) {
        // InputMethodSubtypeArray returns null when its lazily decoded parcel is corrupt.
        val subtype = getSubtypeAt(index) ?: continue
        if (subtype.mode.equals("voice", ignoreCase = true)) return subtype
    }
    return null
}
