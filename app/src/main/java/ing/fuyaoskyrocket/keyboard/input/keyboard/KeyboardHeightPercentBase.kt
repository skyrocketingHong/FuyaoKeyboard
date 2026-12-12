/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.keyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Point
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardSkin
import splitties.dimensions.dp

enum class KeyboardHeightPercentBase(override val stringRes: Int) : ManagedPreferenceEnum {
    DisplayMetrics(R.string.display_metrics),
    RealSize(R.string.real_size)
}

/** Keep settings previews and the real keyboard on the same orientation and dimension rules. */
internal fun Context.keyboardHeightPx(theme: Theme): Int {
    val prefs = AppPrefs.getInstance()
    val config = resources.configuration
    val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    val size = with(prefs.keyboard) { if (landscape) keyboardHeightPercentLandscape else keyboardHeightPercent }
    // Expand the phone's portrait rows for the Pinyin layout. Preserve explicit user sizing and
    // the short landscape layout, even if the corresponding editor also requests fullscreen.
    if (theme.keyboardSkin == KeyboardSkin.Material && config.smallestScreenWidthDp < 600 &&
        !size.sharedPreferences.contains(size.key)
    ) return dp(if (landscape) 158 else 221)

    @Suppress("DEPRECATION")
    val base = when (prefs.advanced.keyboardHeightPercentBase.getValue()) {
        KeyboardHeightPercentBase.DisplayMetrics -> resources.displayMetrics.heightPixels
        KeyboardHeightPercentBase.RealSize -> Point().also { display.getRealSize(it) }.y
            .takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
    }
    return base * size.getValue().coerceIn(10, 90) / 100
}

/** Leave at least 28 dp per letter on phones, or four-fifths of a very narrow window. */
internal fun maxKeyboardSidePaddingDp(widthDp: Int): Int {
    val width = widthDp.coerceAtLeast(0)
    return ((width - minOf(280, width * 4 / 5)) / 2).coerceIn(0, 300)
}
