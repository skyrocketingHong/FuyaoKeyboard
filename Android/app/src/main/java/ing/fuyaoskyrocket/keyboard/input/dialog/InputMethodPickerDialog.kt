/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.dialog

import android.content.Context
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.RimeApi
import ing.fuyaoskyrocket.keyboard.input.KeyboardService
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
import ing.fuyaoskyrocket.ui.component.FuyaoChoiceRow
import ing.fuyaoskyrocket.ui.component.FuyaoTonalButton

object InputMethodPickerDialog {
    suspend fun build(
        rimeConnection: RimeApi,
        service: KeyboardService,
        context: Context
    ): ComponentDialog {
        val entries = InputMethodData.resolve(rimeConnection, service)
        val current = entries.indexOfFirst { it.uniqueName == rimeConnection.inputMethodEntryCached.uniqueName }
        return context.keyboardDialog(context.getString(R.string.choose_input_method)) { close ->
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                entries.forEachIndexed { index, entry ->
                    FuyaoChoiceRow(entry.name, subtitle = null, selected = index == current,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        titleMaxLines = Int.MAX_VALUE, onSelect = {
                            close()
                            if (entry.ime) service.switchInputMethod(entry.uniqueName)
                            else service.postRimeJob { activateIme(entry.uniqueName) }
                        })
                }
            }
            FuyaoTonalButton(stringResource(R.string.rime_title), {
                close()
                AppUtil.launchMainToInputMethodList(context)
            }, Modifier.fillMaxWidth())
        }
    }
}
