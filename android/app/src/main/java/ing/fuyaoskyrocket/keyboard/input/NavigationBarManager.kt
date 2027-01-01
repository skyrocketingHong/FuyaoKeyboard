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
import ing.fuyaoskyrocket.keyboard.hyperos.bottomBarColorArgs
import ing.fuyaoskyrocket.keyboard.utils.DeviceUtil

internal enum class ImeBarMode { Docked, Floating, Hardware }

/** The IME window owns the backdrop. Skin opacity and the choice of dock controls never
 * change how much of it the system lets through. Hardware candidates have no panel below. */
internal fun Window.applyKeyboardBars(theme: Theme, mode: ImeBarMode) {
    val virtual = mode != ImeBarMode.Hardware
    val panel = theme.keyboardPanelColor(theme.hasKeyBorders)
    WindowCompat.setDecorFitsSystemWindows(this, !virtual)
    WindowCompat.getInsetsController(this, decorView).isAppearanceLightNavigationBars = !theme.isDark
    isNavigationBarContrastEnforced = false
    // One UI can reserve an opaque navigation strip outside the drawable IME area.
    @Suppress("DEPRECATION")
    navigationBarColor = when (mode) {
        ImeBarMode.Docked -> if (DeviceUtil.isSamsungOneUI) panel else Color.TRANSPARENT
        ImeBarMode.Floating -> Color.TRANSPARENT
        ImeBarMode.Hardware -> panel
    }
    HyperOsImeBridge.updateBottomBarColor(bottomBarColorArgs(panel, theme.keyTextColor, mode), theme.isDark)
}
