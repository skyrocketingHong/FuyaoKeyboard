package ing.fuyaoskyrocket.keyboard.ui.compose

import android.content.Context
import androidx.activity.ComponentDialog
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.overlay.OverlayDialog

internal fun Context.hostedDialog(
    @StringRes title: Int,
    @StringRes summary: Int,
    actions: @Composable (close: () -> Unit) -> Unit
): ComponentDialog {
    val dialog = ComponentDialog(this, android.R.style.Theme_Translucent_NoTitleBar)
    dialog.setContentView(ComposeView(dialog.context).apply {
        setContent {
            FuyaoKeyboardTheme {
                var visible by remember { mutableStateOf(true) }
                Scaffold(containerColor = Color.Transparent) {
                    OverlayDialog(show = visible, title = stringResource(title), summary = stringResource(summary),
                        onDismissRequest = { visible = false }, onDismissFinished = { dialog.dismiss() }) {
                        actions { visible = false }
                    }
                }
            }
        }
    })
    return dialog
}
