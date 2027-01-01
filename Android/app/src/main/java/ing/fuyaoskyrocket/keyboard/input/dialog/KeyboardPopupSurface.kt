// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.dialog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.AppPanel

/** The IME owns the token and pointer stream, FuyaoUI owns the controls and surface. */
@Composable
internal fun KeyboardPopupSurface(
    modifier: Modifier = Modifier, dialog: Boolean = false, content: @Composable () -> Unit
) {
    val shape = if (dialog) AppUiTheme.shapes.dialog else AppUiTheme.shapes.card
    val elevation = if (dialog) AppUiTheme.elevation.dialog else AppUiTheme.elevation.menu
    val surface = AppUiTheme.palette.surface
    AppPanel(modifier.shadow(elevation, shape.roundedShape(), clip = false), shape.radius, surface) {
        // Some historical styles defer the fill to a window background. IME overlays have none.
        Box(Modifier.background(surface)) { content() }
    }
}
