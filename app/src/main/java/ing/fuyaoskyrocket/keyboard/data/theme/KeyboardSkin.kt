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
    val keyRadiusDp: Int,
) : ManagedPreferenceEnum {
    Classic(R.string.keyboard_skin_classic, keyRadiusDp = 0),
    Material(R.string.keyboard_skin_material, keyRadiusDp = 6);

    fun resolve(classicTheme: Theme, dynamicTheme: Theme.Monet, prefs: ThemePrefs): Theme {
        val choice = prefs.palette(this).getValue()
        if (this == Classic && choice == GboardPalette.Original) return classicTheme
        val borders = if (this == Classic) prefs.keyBorder else prefs.materialKeyBorders
        return choice.resolve(dynamicTheme, borders.getValue()).copy(skin = this)
    }
}

val Theme.keyboardSkin: KeyboardSkin
    get() = (this as? Theme.Monet)?.skin ?: KeyboardSkin.Classic

val Theme.hasKeyBorders: Boolean
    get() = when (keyboardSkin) {
        KeyboardSkin.Classic -> ThemeManager.prefs.keyBorder.getValue()
        KeyboardSkin.Material -> ThemeManager.prefs.materialKeyBorders.getValue()
    }

internal val Theme.hasKeyRipple: Boolean
    get() = keyboardSkin != KeyboardSkin.Classic || ThemeManager.prefs.keyRippleEffect.getValue()

/** Values edited on the Classic page must never leak into the other skins. */
internal fun Theme.classicDimension(preference: ManagedPreference.PInt): Int =
    if (keyboardSkin == KeyboardSkin.Classic) preference.getValue() else preference.defaultValue

internal fun Theme.keyVerticalMarginDp(landscape: Boolean): Int = with(ThemeManager.prefs) {
    classicDimension(if (landscape) keyVerticalMarginLandscape else keyVerticalMargin)
}

fun Theme.keyboardBarColor(classicKeyBorders: Boolean): Int {
    if (ThemeManager.prefs.blurKeyboard.getValue()) return Color.TRANSPARENT
    return when (keyboardSkin) {
        KeyboardSkin.Classic -> if (classicKeyBorders) Color.TRANSPARENT else barColor
        KeyboardSkin.Material -> barColor
    }
}

fun Theme.keyboardPanelColor(keyBorder: Boolean): Int =
    if (keyBorder) backgroundColor else keyboardColor
