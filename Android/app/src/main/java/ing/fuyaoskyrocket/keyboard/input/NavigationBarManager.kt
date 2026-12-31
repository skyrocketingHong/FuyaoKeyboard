/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024-2025 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input

import android.graphics.Color
import android.view.Window
import androidx.core.view.WindowCompat
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.hasKeyBorders
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardPanelColor
import ing.fuyaoskyrocket.keyboard.hyperos.HyperOsImeBridge
import ing.fuyaoskyrocket.keyboard.utils.DeviceUtil

/** The IME window owns the backdrop. Skin opacity and the choice of dock controls never
 * change how much of it the system lets through. Hardware candidates have no panel below. */
internal fun Window.applyKeyboardBars(theme: Theme, virtual: Boolean) {
    val panel = theme.keyboardPanelColor(theme.hasKeyBorders)
    WindowCompat.setDecorFitsSystemWindows(this, !virtual)
    WindowCompat.getInsetsController(this, decorView).isAppearanceLightNavigationBars = !theme.isDark
    isNavigationBarContrastEnforced = false
    // One UI can reserve an opaque navigation strip outside the drawable IME area.
    @Suppress("DEPRECATION")
    navigationBarColor = if (virtual && !DeviceUtil.isSamsungOneUI) Color.TRANSPARENT else panel
    HyperOsImeBridge.updateBottomBarColor(panel, theme.keyTextColor, theme.isDark, transparent = virtual)
}
