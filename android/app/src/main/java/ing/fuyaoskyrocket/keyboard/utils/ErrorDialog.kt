/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.utils

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.ui.compose.hostedDialog
import ing.fuyaoskyrocket.ui.component.FuyaoButton
import ing.fuyaoskyrocket.ui.component.FuyaoText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ing.fuyaoskyrocket.keyboard.R

suspend fun Context.importErrorDialog(message: String) {
    withContext(Dispatchers.Main.immediate) {
        hostedDialog(R.string.import_error) { close ->
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.weight(1f, fill = false).heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    SelectionContainer { FuyaoText(message) }
                }
                FuyaoButton(stringResource(android.R.string.ok), close, Modifier.fillMaxWidth())
            }
        }.show()
    }
}

suspend fun Context.importErrorDialog(t: Throwable) {
    importErrorDialog(t.localizedMessage ?: t.stackTraceToString())
}

suspend fun Context.importErrorDialog(@StringRes resId: Int, vararg formatArgs: Any?) {
    importErrorDialog(getString(resId, *formatArgs))
}
