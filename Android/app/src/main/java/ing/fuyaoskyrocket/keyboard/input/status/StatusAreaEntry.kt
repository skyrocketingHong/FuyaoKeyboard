/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.status

import ing.fuyaoskyrocket.keyboard.input.bar.ToolbarAction

import androidx.annotation.DrawableRes
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.Action

sealed class StatusAreaEntry(
    val label: String,
    @DrawableRes
    val icon: Int,
    val active: Boolean
) {
    internal class Shortcut(val action: ToolbarAction, label: String) :
        StatusAreaEntry(label, action.icon, false)

    class RimeEngine(val action: Action, label: String, icon: Int, active: Boolean) :
        StatusAreaEntry(label, icon, active)

    companion object {
        fun fromAction(action: Action): RimeEngine {
            val drawable = if (action.name == "schema" && action.icon == "rime")
                R.drawable.ic_status_rime else 0
            return RimeEngine(action, action.shortText, drawable, action.isChecked)
        }
    }
}
