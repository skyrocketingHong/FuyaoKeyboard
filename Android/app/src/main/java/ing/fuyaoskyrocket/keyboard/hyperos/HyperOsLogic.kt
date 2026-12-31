/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.hyperos

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import ing.fuyaoskyrocket.keyboard.input.ImeBarMode

// Pure logic of HyperOsImeBridge: no framework access, so it is unit-tested on the host JVM.

internal const val NOT_SET = "not set"
internal const val UNKNOWN = "unknown"

internal fun formatValue(value: String?): String = value?.takeIf { it.isNotBlank() } ?: NOT_SET

internal fun formatPx(value: Int?): String = value?.let { "$it px" } ?: UNKNOWN

internal fun formatPxPair(first: Int?, second: Int?): String =
    if (first == null || second == null) UNKNOWN else "$first px / $second px"

internal fun formatAndroidVersion(release: String, apiLevel: Int): String = "$release (API $apiLevel)"

/** Arguments of `customizeBottomViewColor(boolean, int, int, int)`. */
internal data class BottomBarColorArgs(
    val flag: Boolean,
    val background: Int,
    val foreground: Int,
    val secondary: Int,
)

/**
 * Only the MIUI background is cleared. Passing three zero colors also hides the two
 * system controls, while their hit targets stay active. Check against the panel color
 * because an IME has no access to the actual pixels in the foreground app.
 */
internal fun bottomBarColorArgs(
    backgroundColor: Int,
    foregroundColor: Int,
    mode: ImeBarMode
): BottomBarColorArgs {
    // In floating mode release the vendor customization altogether. There is no dock
    // under the keys, and no panel color to apply at the bottom of the screen.
    if (mode == ImeBarMode.Floating) return BottomBarColorArgs(false, 0, 0, 0)
    val panel = Color(backgroundColor or 0xff000000.toInt())
    val base = panel.luminance()
    fun contrast(ink: Color): Float {
        val brightness = ink.luminance()
        return (maxOf(base, brightness) + 0.05f) / (minOf(base, brightness) + 0.05f)
    }

    val opaque = foregroundColor or 0xff000000.toInt()
    val icon = when {
        contrast(Color(opaque)) >= 4.5f -> opaque
        contrast(Color.Black) >= contrast(Color.White) -> 0xff000000.toInt()
        else -> 0xffffffff.toInt()
    }
    val muted = (icon and 0xffffff) or 0xb8000000.toInt()
    val secondary = if (contrast(Color(muted).compositeOver(panel)) >= 3f) muted else icon
    return BottomBarColorArgs(true, if (mode == ImeBarMode.Docked) 0 else backgroundColor, icon, secondary)
}

/** Argument of `setMiuiPhraseThemeFollowInputMethod(int)`. */
internal fun phraseThemeArg(isDark: Boolean): Int = if (isDark) 2 else 1
