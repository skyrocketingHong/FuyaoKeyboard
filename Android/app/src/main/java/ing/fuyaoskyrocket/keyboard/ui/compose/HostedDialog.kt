package ing.fuyaoskyrocket.keyboard.ui.compose

import ing.fuyaoskyrocket.ui.component.FuyaoDialog
import android.content.Context
import androidx.activity.ComponentDialog
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource

internal fun Context.hostedDialog(
    @StringRes title: Int,
    @StringRes summary: Int? = null,
    actions: @Composable (close: () -> Unit) -> Unit
): ComponentDialog {
    val dialog = ComponentDialog(this, android.R.style.Theme_Translucent_NoTitleBar)
    dialog.setContentView(ComposeView(dialog.context).apply {
        setContent {
            SettingsTheme {
                var visible by remember { mutableStateOf(true) }
                FuyaoDialog(show = visible, title = stringResource(title), summary = summary?.let { stringResource(it) },
                    onDismissRequest = { visible = false }, onDismissFinished = { dialog.dismiss() }) {
                    actions { visible = false }
                }
            }
        }
    })
    return dialog
}
