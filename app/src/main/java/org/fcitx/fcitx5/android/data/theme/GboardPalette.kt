/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Color
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceEnum
import org.fcitx.fcitx5.android.utils.alpha
import org.fcitx.fcitx5.android.utils.appContext

/** Panel, letter, function and accent colors from the supplied Gboard 18.8.3 stylesheets. */
enum class GboardPalette(
    override val stringRes: Int,
    private val panel: Long = 0,
    private val letter: Long = 0,
    private val function: Long = 0,
    private val accent: Long = 0,
) : ManagedPreferenceEnum {
    Dynamic(R.string.gboard_palette_dynamic),
    MaterialLight(R.string.gboard_palette_material_light, 0xffeceff1, 0xfffbfbfc, 0xffdfe2e4, 0xff4db6ac),
    MaterialDark(R.string.gboard_palette_material_dark, 0xff263238, 0xff404a50, 0xff313c42, 0xff80cbc4),
    GoogleBlueLight(R.string.gboard_palette_google_blue_light, 0xfff8f9fa, 0xffffffff, 0xffccced5, 0xff1a73e8),
    GoogleBlueDark(R.string.gboard_palette_google_blue_dark, 0xff363b40, 0xff484c4f, 0xff373c41, 0xff5e97f6),
    Black(R.string.gboard_palette_black, 0xff000000, 0xff2e2e2e, 0xff141414, 0xff80cbc4),
    Blue(R.string.gboard_palette_blue, 0xff1565c0, 0xff3f80cb, 0xff2771c4, 0xff2196f3),
    BlueGrey(R.string.gboard_palette_blue_grey, 0xff37474f, 0xff5b686e, 0xff46555c, 0xff78909c),
    Brown(R.string.gboard_palette_brown, 0xff4e342e, 0xff6d5853, 0xff5b433e, 0xff8d6e63),
    Cyan(R.string.gboard_palette_cyan, 0xff80deea, 0xfface9f1, 0xff99e4ee, 0xff00acc1),
    DeepPurple(R.string.gboard_palette_deep_purple, 0xff4527a0, 0xff664db1, 0xff5337a7, 0xff9575cd),
    Green(R.string.gboard_palette_green, 0xff43a047, 0xff64b168, 0xff51a755, 0xff2d7d32),
    LightPink(R.string.gboard_palette_light_pink, 0xfff8bbd0, 0xfffad2e0, 0xfff9c8d9, 0xffe36087),
    Pink(R.string.gboard_palette_pink, 0xffad1457, 0xffbb3e75, 0xffb32664, 0xfff50057),
    Red(R.string.gboard_palette_red, 0xffc62828, 0xffd04e4e, 0xffca3838, 0xfff44336),
    Sand(R.string.gboard_palette_sand, 0xffdacdc5, 0xfff0ebe7, 0xffe7dfda, 0xffff7276),
    Teal(R.string.gboard_palette_teal, 0xff00695c, 0xff2e8479, 0xff147468, 0xff4db6ac);

    val swatchColor: Int?
        get() = if (this == Dynamic) null else panel.toInt()

    fun resolve(dynamicTheme: Theme.Monet, bordered: Boolean): Theme.Monet {
        if (this == Dynamic) {
            return dynamicTheme.copy(
                skin = KeyboardSkin.Material,
                altKeyTextColor = appContext.getColor(
                    if (dynamicTheme.isDark) android.R.color.system_on_secondary_container_dark
                    else android.R.color.system_on_secondary_container_light
                ),
                spaceBarColor = dynamicTheme.barColor,
            )
        }
        val surface = when {
            !bordered -> panel.toInt()
            this == GoogleBlueLight -> 0xffe8eaed.toInt()
            this == GoogleBlueDark -> 0xff292e33.toInt()
            else -> panel.toInt()
        }
        val primary = when {
            !bordered -> accent.toInt()
            this == MaterialLight -> 0xff5cb5ab.toInt()
            this == MaterialDark -> 0xff6eaca8.toInt()
            else -> accent.toInt()
        }
        val ink = foreground(surface)
        val onPrimary = foreground(primary)
        val key = readableSurface(letter.toInt(), surface, ink)
        val actionKey = readableSurface(function.toInt(), surface, ink)
        return dynamicTheme.copy(
            name = "Gboard-$name",
            skin = KeyboardSkin.Material,
            isDark = ink == Color.WHITE,
            backgroundColor = surface,
            barColor = surface,
            keyboardColor = surface,
            keyBackgroundColor = key,
            keyTextColor = ink,
            candidateTextColor = ink,
            candidateLabelColor = ink,
            candidateCommentColor = ink,
            altKeyBackgroundColor = actionKey,
            altKeyTextColor = ink,
            accentKeyBackgroundColor = primary,
            accentKeyTextColor = onPrimary,
            keyPressHighlightColor = ink.alpha(0.14f),
            popupBackgroundColor = key,
            popupTextColor = ink,
            spaceBarColor = actionKey,
            dividerColor = ink.alpha(0.18f),
            clipboardEntryColor = key,
            genericActiveBackgroundColor = primary,
            genericActiveForegroundColor = onPrimary,
        )
    }

    private fun foreground(surface: Int): Int =
        if (ColorUtils.calculateContrast(Color.WHITE, surface) >= 4.5) Color.WHITE else Color.BLACK

    // Hints and the toolbar share a foreground, so both the panel and key need enough contrast.
    private fun readableSurface(key: Int, panel: Int, ink: Int): Int {
        if (ColorUtils.calculateContrast(ink, key) >= 4.5) return key
        for (step in 1..9) {
            val adjusted = ColorUtils.blendARGB(key, panel, step / 10f)
            if (ColorUtils.calculateContrast(ink, adjusted) >= 4.5) return adjusted
        }
        return panel
    }
}
