/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.popup

import android.content.Context
import android.graphics.Rect
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyDef
import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.FuyaoIcon

internal class PopupMenuUi(
    ctx: Context,
    outerBounds: Rect,
    triggerBounds: Rect,
    onDismissSelf: PopupContainerUi.() -> Unit,
    private val items: Array<KeyDef.Popup.Menu.Item>
) : PopupContainerUi(ctx, outerBounds, triggerBounds, onDismissSelf, items.size, menu = true) {

    @Composable
    override fun Cell(index: Int, tint: Color) {
        val item = items[index]
        FuyaoIcon(ImageVector.vectorResource(item.icon), stringResource(item.label),
            Modifier.size(AppUiTheme.icons.actionSize), tint)
    }

    override fun onTrigger() = items.getOrNull(focusedIndex)?.action
}
