/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.data.theme

import android.graphics.Color
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum

enum class KeyboardSkin(
    override val stringRes: Int,
    val keyRadiusDp: Float,
    val defaultPalette: GboardPalette,
) : ManagedPreferenceEnum {
    Classic(R.string.keyboard_skin_classic, 0f, GboardPalette.Original),
    Material(R.string.keyboard_skin_material, 6f, GboardPalette.Dynamic),
    Apple(R.string.keyboard_skin_apple, 9.5f, GboardPalette.AppleGlass);

    fun supports(palette: GboardPalette) = when (palette) {
        GboardPalette.Original -> this == Classic
        GboardPalette.AppleGlass -> this == Apple
        GboardPalette.NoBackground -> this != Classic
        else -> true
    }

    internal val panelDefaults get() = if (this == Apple) PanelDefaults.Apple else PanelDefaults.Standard

    fun resolve(classicTheme: Theme, dynamicTheme: Theme.Monet, prefs: ThemePrefs): Theme {
        val choice = prefs.palette(this).getValue().takeIf(::supports) ?: defaultPalette
        if (this == Classic && choice == GboardPalette.Original) {
            val popup = keyboardForeground(classicTheme.popupBackgroundColor, classicTheme.popupTextColor)
            val active = keyboardForeground(classicTheme.genericActiveBackgroundColor, classicTheme.genericActiveForegroundColor)
            return when (classicTheme) {
                is Theme.Custom -> classicTheme.copy(popupTextColor = popup, genericActiveForegroundColor = active)
                is Theme.Builtin -> classicTheme.copy(popupTextColor = popup, genericActiveForegroundColor = active)
                is Theme.Monet -> classicTheme.copy(popupTextColor = popup, genericActiveForegroundColor = active)
            }
        }
        return choice.resolve(dynamicTheme, hasBorders(prefs)).copy(skin = this)
    }

    internal fun hasBorders(prefs: ThemePrefs) = when (this) {
        Classic -> prefs.keyBorder.getValue()
        Material -> prefs.palette(this).getValue() != GboardPalette.NoBackground && prefs.materialKeyBorders.getValue()
        Apple -> prefs.palette(this).getValue() != GboardPalette.NoBackground
    }
}

internal enum class PanelDefaults(
    val transparent: Boolean, val opacity: Int, val blurDp: Int, val radiusDp: Int,
    val darkBase: Int, val lightBase: Int, val darkEdge: Float, val lightEdge: Float
) {
    Standard(false, 58, 44, 0, 0xff121417.toInt(), 0xfff4f6f9.toInt(), .16f, .34f),
    Apple(true, 46, 52, 26, 0xff181b20.toInt(), 0xffe8edf3.toInt(), .18f, .38f)
}

val Theme.keyboardSkin: KeyboardSkin
    get() = (this as? Theme.Monet)?.skin ?: KeyboardSkin.Classic

/** Only the dedicated Apple Glass palette overrides the selected surface roles. */
internal val Theme.appleGlass: Boolean
    get() = keyboardSkin == KeyboardSkin.Apple && name == GboardPalette.AppleGlass.name

val Theme.hasKeyBorders: Boolean
    get() = keyboardSkin.hasBorders(ThemeManager.prefs)

/** Values edited on the Classic page must never leak into the other skins. */
internal fun Theme.classicDimension(preference: ManagedPreference.PInt): Int =
    if (keyboardSkin == KeyboardSkin.Classic) preference.getValue() else preference.defaultValue

internal fun Theme.keyVerticalMarginDp(landscape: Boolean): Int = with(ThemeManager.prefs) {
    classicDimension(if (landscape) keyVerticalMarginLandscape else keyVerticalMargin)
}

fun Theme.keyboardBarColor(): Int =
    if (ThemeManager.prefs.blurKeyboard.getValue() || (this is Theme.Custom && backgroundImage != null)) Color.TRANSPARENT else barColor

fun Theme.keyboardPanelColor(keyBorder: Boolean): Int =
    if (keyBorder || (this is Theme.Monet && keyboardColor == Color.TRANSPARENT)) backgroundColor else keyboardColor
