/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.status

import android.view.View

/** A snapshot of one shortcut, binary preference or live Rime action. */
internal class StatusAreaEntry(
    val label: String, val checked: Boolean? = null, val select: (View) -> Unit
) {
    val display = when (checked) {
        null -> label
        true -> "$label ✓"
        false -> "$label ○"
    }
}
