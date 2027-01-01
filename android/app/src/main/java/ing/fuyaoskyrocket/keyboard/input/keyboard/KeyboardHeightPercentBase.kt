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
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum
import splitties.dimensions.dp

enum class KeyboardHeightPercentBase(override val stringRes: Int) : ManagedPreferenceEnum {
    DisplayMetrics(R.string.display_metrics),
    RealSize(R.string.real_size)
}

internal val keyboardHeightRange = 10..90
internal val bottomPaddingRange = 0..100
internal val bottomInsetOffsetRange = -48..48

internal fun defaultKeyboardHeightPercent(landscape: Boolean) = if (landscape) 41 else 24

internal fun keyboardHeightPx(basePx: Int, percent: Int): Int =
    basePx * percent.coerceIn(keyboardHeightRange) / 100

internal data class KeyboardSize(
    val heightPx: Int,
    val sidePaddingPx: Int,
    val bottomPaddingPx: Int,
    val avoidBottomBar: Boolean,
    val bottomInsetOffsetPx: Int,
    val floatingWidthPx: Int
)

internal data class KeyboardSizeDraft(val field: ManagedPreference.PInt, val value: Int)

/** Keep settings previews and the real keyboard on the same orientation and dimension rules. */
internal fun Context.keyboardSize(draft: KeyboardSizeDraft? = null): KeyboardSize {
    val prefs = AppPrefs.getInstance()
    val config = resources.configuration
    val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    fun value(portrait: ManagedPreference.PInt, horizontal: ManagedPreference.PInt): Int {
        val field = if (landscape) horizontal else portrait
        return if (draft != null && draft.field === field) draft.value else field.getValue()
    }

    @Suppress("DEPRECATION")
    val base = when (prefs.advanced.keyboardHeightPercentBase.getValue()) {
        KeyboardHeightPercentBase.DisplayMetrics -> resources.displayMetrics.heightPixels
        KeyboardHeightPercentBase.RealSize -> Point().also { display.getRealSize(it) }.y
            .takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
    }
    return with(prefs.keyboard) {
        val ignore = if (landscape) ignoreSystemWindowInsetsLandscape else ignoreSystemWindowInsets
        val side = value(keyboardSidePadding, keyboardSidePaddingLandscape)
        val bottom = value(keyboardBottomPadding, keyboardBottomPaddingLandscape)
        val offset = value(bottomInsetOffset, bottomInsetOffsetLandscape)
        val layout = this@keyboardSize.landscapeLayout()
        val body = keyboardHeightPx(base, value(keyboardHeightPercent, keyboardHeightPercentLandscape))
        if (layout == LandscapeLayout.Floating) {
            val width = (draft?.takeIf { it.field === floatingWidth }?.value ?: floatingWidth.getValue())
                .coerceIn(280, 520)
            // Leave docked offsets untouched for the next time the keyboard is pinned.
            KeyboardSize(body.coerceIn(dp(112), dp(240)), 0, 0, false, 0, dp(width))
        } else KeyboardSize(
            body,
            dp(side.coerceIn(0, maxKeyboardSidePaddingDp(config.screenWidthDp, layout.split))),
            dp(bottom.coerceIn(bottomPaddingRange)),
            !ignore.getValue(),
            dp(offset.coerceIn(bottomInsetOffsetRange)),
            0
        )
    }
}

/** Leave at least 28 dp per letter on phones, or four-fifths of a very narrow window. */
internal fun maxKeyboardSidePaddingDp(widthDp: Int, split: Boolean = false): Int {
    val width = widthDp.coerceAtLeast(0)
    // Split hands share their width with a gutter and optionally three columns of digits.
    val minimum = if (split) 440 else minOf(280, width * 4 / 5)
    return ((width - minimum) / 2).coerceIn(0, 300)
}
