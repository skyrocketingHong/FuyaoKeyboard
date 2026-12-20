// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.dialog

import android.content.Context
import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoKeyboardTheme
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.FuyaoCard
import ing.fuyaoskyrocket.ui.component.FuyaoText

// KeyboardService attaches the IME token to this one window. A nested
// Compose Dialog would require an Activity token that the IME does not own.
internal fun Context.keyboardDialog(
    title: String, content: @Composable (close: () -> Unit) -> Unit
): ComponentDialog {
    val host = ComponentDialog(this, R.style.Theme_DialogTheme)
    host.setTitle(title)
    host.setCanceledOnTouchOutside(true)
    host.window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
    host.setContentView(ComposeView(host.context).apply {
        setContent {
            FuyaoKeyboardTheme {
                FuyaoCard(Modifier.widthIn(max = 440.dp).fillMaxWidth()) {
                    val scroll = rememberScrollState()
                    Column(Modifier.fillMaxWidth().background(AppUiTheme.palette.surface)) {
                        FuyaoText(title, Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                            style = AppUiTheme.textStyles.itemTitle)
                        Column(Modifier.fillMaxWidth().keyboardScrollEdge(scroll)
                            .verticalScroll(scroll, overscrollEffect = null)
                            .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            content(host::dismiss)
                        }
                    }
                }
            }
        }
    })
    return host
}
