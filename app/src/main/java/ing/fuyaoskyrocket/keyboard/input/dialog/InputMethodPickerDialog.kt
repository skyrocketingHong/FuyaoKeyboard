/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.dialog

import android.content.Context
import android.view.ContextThemeWrapper
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.RimeApi
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import ing.fuyaoskyrocket.keyboard.input.KeyboardService
import ing.fuyaoskyrocket.keyboard.utils.AppUtil

object InputMethodPickerDialog {
    suspend fun build(
        rimeConnection: RimeApi,
        service: KeyboardService,
        context: Context
    ): AlertDialog {
        val entries = InputMethodData.resolve(rimeConnection, service)
        val current = entries.indexOfFirst { it.uniqueName == rimeConnection.inputMethodEntryCached.uniqueName }
        val themed = ContextThemeWrapper(context, R.style.Theme_KeyboardAppTheme)
        return MaterialAlertDialogBuilder(themed)
            .setTitle(R.string.choose_input_method)
            .setSingleChoiceItems(entries.map { it.name }.toTypedArray(), current) { dialog, index ->
                val entry = entries[index]
                dialog.dismiss()
                if (entry.ime) service.switchInputMethod(entry.uniqueName)
                else service.postRimeJob { activateIme(entry.uniqueName) }
            }
            .setNeutralButton(R.string.rime_title) { _, _ -> AppUtil.launchMainToInputMethodList(context) }
            .create().also { it.listView?.keyboardScrollEdge() }
    }
}
