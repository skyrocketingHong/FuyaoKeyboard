// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*

/** Draft lifetime and clipboard access belong to the caller. */
@Composable
internal fun ClipboardEditor(
    state: TextFieldState, label: String, focus: FocusRequester, busy: Boolean,
    cancel: () -> Unit, save: () -> Unit, copy: (() -> Unit)? = null,
    sensitive: Boolean = false, error: Int = 0, allowBlank: Boolean = false
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FuyaoTextField(
            state = state, label = label, useLabelAsPlaceholder = true,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 8),
            readOnly = busy,
            keyboardOptions = if (sensitive) KeyboardOptions(keyboardType = KeyboardType.Password)
                else KeyboardOptions.Default
        )
        if (error != 0) FuyaoText(stringResource(error), color = AppUiTheme.errorText)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (copy != null) FuyaoTonalButton(stringResource(android.R.string.copy), onClick = copy,
                enabled = !busy, modifier = Modifier.weight(1f))
            FuyaoTextButton(stringResource(android.R.string.cancel), onClick = cancel,
                enabled = !busy, modifier = Modifier.weight(1f))
            FuyaoButton(stringResource(R.string.save), onClick = save,
                enabled = !busy && (allowBlank || state.text.isNotBlank()), modifier = Modifier.weight(1f))
        }
    }
}
