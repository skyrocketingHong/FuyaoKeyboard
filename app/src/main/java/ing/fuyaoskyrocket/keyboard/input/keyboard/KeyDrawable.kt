/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.keyboard

import ing.fuyaoskyrocket.keyboard.data.theme.appleGlass

import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardSkin
import ing.fuyaoskyrocket.keyboard.utils.ContinuousRoundRectDrawable
import ing.fuyaoskyrocket.keyboard.utils.alpha

fun radiusDrawable(
    r: Float, @ColorInt
    color: Int = Color.WHITE
): Drawable = ContinuousRoundRectDrawable(color, r)

fun insetRadiusDrawable(
    hInset: Int,
    vInset: Int,
    r: Float = 0f,
    @ColorInt color: Int = Color.WHITE
): Drawable = InsetDrawable(
    radiusDrawable(r, color),
    hInset, vInset, hInset, vInset
)

/** Alpha is the contribution above the single blurred panel, independent of panel opacity. */
internal fun glassColor(skin: KeyboardSkin, dark: Boolean, role: GlassRole, surface: Int): Int {
    if (skin == KeyboardSkin.Apple && role != GlassRole.Popup) return appleCap(dark, role).top
    return when (role) {
        GlassRole.Letter -> Color.WHITE.alpha(if (dark) .19f else .83f)
        GlassRole.Function -> if (dark) Color.WHITE.alpha(.11f) else 0xffdce2ea.toInt().alpha(.69f)
        GlassRole.Action -> surface.alpha(.92f)
        // Popups extend beyond the tinted panel and must carry their own background.
        GlassRole.Popup -> surface.alpha(.94f)
    }
}

internal fun paletteGlassColor(surface: Int, role: GlassRole): Int {
    val cap = when (role) {
        GlassRole.Letter -> 230
        GlassRole.Function -> 214
        GlassRole.Popup -> 240
        GlassRole.Action -> 255
    }
    return ColorUtils.setAlphaComponent(surface, minOf(surface ushr 24, cap))
}

internal fun Theme.frostedSurface(surface: Int, role: GlassRole): Int = when {
    !ThemeManager.prefs.blurKeyboard.getValue() -> surface
    keyboardSkin == KeyboardSkin.Apple && !appleGlass -> paletteGlassColor(surface, role)
    else -> glassColor(keyboardSkin, isDark, role, surface)
}

internal fun tonalCap(color: Int): CapFill {
    val alpha = color ushr 24
    fun shade(tone: Int) = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(color, tone, .025f), alpha)
    return CapFill(shade(Color.WHITE), shade(Color.BLACK))
}
