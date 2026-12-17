// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.clipboard

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.FuyaoIcon
import ing.fuyaoskyrocket.ui.component.FuyaoPreference

@Composable
internal fun ClipboardMenu(pinned: Boolean, sensitive: Boolean, split: Boolean, select: (Int) -> Unit) {
    @Composable
    fun item(label: Int, icon: Int) {
        val ink = if (label == R.string.delete) AppUiTheme.errorText else AppUiTheme.palette.foreground
        FuyaoPreference(
            title = stringResource(label), titleColor = ink, onClick = { select(label) },
            leading = { FuyaoIcon(ImageVector.vectorResource(icon), null, tint = ink) }
        )
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        if (pinned) item(R.string.unpin, R.drawable.ic_ms_keep_off)
        else item(R.string.pin, R.drawable.ic_ms_push_pin)
        if (split && !sensitive) item(R.string.clipboard_split, R.drawable.ic_ms_segment)
        if (!sensitive) item(R.string.phrase_add, R.drawable.ic_ms_add)
        item(R.string.edit, R.drawable.ic_ms_edit)
        item(R.string.share, R.drawable.ic_ms_share)
        item(R.string.delete, R.drawable.ic_ms_delete)
    }
}
