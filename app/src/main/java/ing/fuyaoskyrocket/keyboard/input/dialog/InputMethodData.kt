/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.dialog

import android.content.Context
import ing.fuyaoskyrocket.keyboard.core.RimeApi
import ing.fuyaoskyrocket.keyboard.utils.InputMethodUtil
import ing.fuyaoskyrocket.keyboard.utils.inputMethodManager

data class InputMethodData(
    val uniqueName: String,
    val name: String,
    val ime: Boolean
) {
    companion object {
        suspend fun resolve(rimeConnection: RimeApi, context: Context): List<InputMethodData> {
            val enabled = rimeConnection.enabledIme()
                .map { InputMethodData(it.uniqueName, it.displayName, false) }
                .toMutableList()
            enabled += context.inputMethodManager.enabledInputMethodList
                .filterNotNull()
                .filterNot { it.id == InputMethodUtil.componentName }
                .map {
                    val label = it.loadLabel(context.packageManager).toString()
                    InputMethodData(it.id, label, true)
                }
            return enabled.toList()
        }
    }
}
