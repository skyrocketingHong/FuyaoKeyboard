/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input

import androidx.annotation.DrawableRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.InputMethodEntry

object StatusIconMapping {
    @DrawableRes
    fun fromEntry(entry: InputMethodEntry): Int =
        if (entry.ascii) R.drawable.ic_status_latin_direct else R.drawable.ic_status_rime
}
