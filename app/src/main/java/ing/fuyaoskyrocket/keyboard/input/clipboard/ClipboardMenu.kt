// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.clipboard

import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R

@Composable
internal fun ClipboardMenu(
    pinned: Boolean, sensitive: Boolean, dismiss: () -> Unit, select: (Int) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    @Composable
    fun item(label: Int, icon: Int) {
        val ink = if (label == R.string.delete) colors.error else colors.onSurface
        DropdownMenuItem(
            text = { Text(stringResource(label), color = ink) },
            leadingIcon = { Icon(painterResource(icon), null, Modifier.size(24.dp), tint = ink) },
            onClick = { select(label) }
        )
    }
    DropdownMenu(expanded = true, onDismissRequest = dismiss, shape = MaterialTheme.shapes.large,
        containerColor = colors.surfaceContainer) {
        if (pinned) item(R.string.unpin, R.drawable.ic_outline_push_pin_24)
        else item(R.string.pin, R.drawable.ic_baseline_push_pin_24)
        if (!sensitive) item(R.string.phrase_add, R.drawable.ic_baseline_plus_24)
        item(R.string.edit, R.drawable.ic_baseline_edit_24)
        item(R.string.share, R.drawable.ic_baseline_share_24)
        HorizontalDivider()
        item(R.string.delete, R.drawable.ic_baseline_delete_24)
    }
}
