// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.dialog

import android.content.Context
import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.KeyboardMotion
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoKeyboardTheme
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.FuyaoText

// KeyboardService attaches the IME token to this one window. A nested
// Compose Dialog would require an Activity token that the IME does not own.
internal fun Context.keyboardDialog(
    title: String, content: @Composable (close: () -> Unit) -> Unit
): ComponentDialog {
    val host = ComponentDialog(this, R.style.Theme_DialogTheme)
    if (!KeyboardMotion.animatePopup(this)) host.window?.setWindowAnimations(0)
    host.setTitle(title)
    host.setCanceledOnTouchOutside(true)
    host.window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
    host.setContentView(ComposeView(host.context).apply {
        setContent {
            FuyaoKeyboardTheme {
                KeyboardPopupSurface(Modifier.widthIn(max = 440.dp).fillMaxWidth(), dialog = true) {
                    val scroll = rememberScrollState()
                    val inset = AppUiTheme.metrics.dialogListPreferredItemPaddingHorizontal
                    Column(Modifier.fillMaxWidth().keyboardScrollEdge(scroll)
                        .verticalScroll(scroll, overscrollEffect = null)
                        .padding(horizontal = inset, vertical = AppUiTheme.spacing.bodyVerticalPadding),
                        verticalArrangement = Arrangement.spacedBy(AppUiTheme.spacing.sectionGap)) {
                        FuyaoText(title, Modifier.semantics { heading() }, style = AppUiTheme.textStyles.itemTitle,
                            color = AppUiTheme.palette.surfaceContent)
                        content(host::dismiss)
                    }
                }
            }
        }
    })
    return host
}
