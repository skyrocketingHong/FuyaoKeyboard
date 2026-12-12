/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.data.theme

import android.graphics.Color
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum
import ing.fuyaoskyrocket.keyboard.utils.alpha

enum class KeyboardSkin(
    override val stringRes: Int,
    val keyRadiusDp: Int,
) : ManagedPreferenceEnum {
    Classic(R.string.keyboard_skin_classic, keyRadiusDp = 0),
    Material(R.string.keyboard_skin_material, keyRadiusDp = 6),
    Hyper(R.string.keyboard_skin_hyper, keyRadiusDp = 10);

    fun resolve(
        classicTheme: Theme,
        dynamicTheme: Theme.Monet,
        prefs: ThemePrefs,
    ): Theme = when (this) {
        Classic -> classicTheme
        Material -> prefs.materialPalette.getValue().resolve(dynamicTheme, prefs.materialKeyBorders.getValue())
        Hyper -> {
            val colors = if (dynamicTheme.isDark) HyperColors.Dark else HyperColors.Light
            dynamicTheme.copy(
                skin = Hyper,
                backgroundColor = colors.panel,
                barColor = colors.panel,
                keyboardColor = colors.panel,
                keyBackgroundColor = colors.key,
                keyTextColor = colors.text,
                candidateTextColor = colors.text,
                candidateLabelColor = colors.text,
                candidateCommentColor = colors.secondaryText,
                altKeyBackgroundColor = colors.secondaryKey,
                altKeyTextColor = colors.text,
                accentKeyBackgroundColor = colors.accent,
                accentKeyTextColor = colors.onAccent,
                keyPressHighlightColor = colors.text.alpha(0.14f),
                popupBackgroundColor = colors.key,
                popupTextColor = colors.text,
                spaceBarColor = colors.secondaryKey,
                dividerColor = colors.divider,
                clipboardEntryColor = colors.key,
                genericActiveBackgroundColor = colors.accent,
                genericActiveForegroundColor = colors.onAccent,
            )
        }
    }

    private data class HyperColors(
        val panel: Int,
        val key: Int,
        val secondaryKey: Int,
        val text: Int,
        val secondaryText: Int,
        val accent: Int,
        val onAccent: Int,
        val divider: Int,
    ) {
        companion object {
            val Light = HyperColors(
                0xffe7edf2.toInt(), 0xfff7fafc.toInt(), 0xffd5e0e8.toInt(), 0xff182932.toInt(),
                0xff334a57.toInt(), 0xff295867.toInt(), 0xfff5fbff.toInt(), 0xff96aeb7.toInt(),
            )
            val Dark = HyperColors(
                0xff1e2931.toInt(), 0xff30414b.toInt(), 0xff3f535f.toInt(), 0xffedf5f8.toInt(),
                0xffc1d4dc.toInt(), 0xff9bd0db.toInt(), 0xff172e34.toInt(), 0xff516a75.toInt(),
            )
        }
    }
}

val Theme.keyboardSkin: KeyboardSkin
    get() = (this as? Theme.Monet)?.skin ?: KeyboardSkin.Classic

val Theme.hasKeyBorders: Boolean
    get() = when (keyboardSkin) {
        KeyboardSkin.Classic -> ThemeManager.prefs.keyBorder.getValue()
        KeyboardSkin.Material -> ThemeManager.prefs.materialKeyBorders.getValue()
        KeyboardSkin.Hyper -> true
    }

internal val Theme.hasKeyRipple: Boolean
    get() = keyboardSkin != KeyboardSkin.Classic || ThemeManager.prefs.keyRippleEffect.getValue()

/** Values edited on the Classic page must never leak into the other skins. */
internal fun Theme.classicDimension(preference: ManagedPreference.PInt): Int =
    if (keyboardSkin == KeyboardSkin.Classic) preference.getValue() else preference.defaultValue

internal fun Theme.keyVerticalMarginDp(landscape: Boolean): Int = with(ThemeManager.prefs) {
    classicDimension(if (landscape) keyVerticalMarginLandscape else keyVerticalMargin)
}

fun Theme.keyboardBarColor(classicKeyBorders: Boolean): Int = when (keyboardSkin) {
    KeyboardSkin.Classic -> if (classicKeyBorders) Color.TRANSPARENT else barColor
    KeyboardSkin.Material -> barColor
    KeyboardSkin.Hyper -> Color.TRANSPARENT
}

fun Theme.keyboardPanelColor(keyBorder: Boolean): Int =
    if (keyBorder) backgroundColor else keyboardColor
