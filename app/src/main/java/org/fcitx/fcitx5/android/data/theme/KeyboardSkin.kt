/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package org.fcitx.fcitx5.android.data.theme

import android.graphics.Color
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceEnum
import org.fcitx.fcitx5.android.utils.alpha
import org.fcitx.fcitx5.android.utils.appContext

enum class KeyboardSkin(
    override val stringRes: Int,
    val keyRadiusDp: Int,
    val panelRadiusDp: Int = 0,
) : ManagedPreferenceEnum {
    Classic(R.string.keyboard_skin_classic, keyRadiusDp = 0),
    Material(R.string.keyboard_skin_material, keyRadiusDp = 6),
    Hyper(R.string.keyboard_skin_hyper, keyRadiusDp = 10, panelRadiusDp = 16);

    fun resolve(classicTheme: Theme, dynamicTheme: Theme.Monet): Theme = when (this) {
        Classic -> classicTheme
        Material -> dynamicTheme.copy(
            skin = Material,
            altKeyTextColor = appContext.getColor(
                if (dynamicTheme.isDark) android.R.color.system_on_secondary_container_dark
                else android.R.color.system_on_secondary_container_light
            ),
            spaceBarColor = dynamicTheme.barColor,
        )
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

fun Theme.keyboardBarColor(classicKeyBorders: Boolean): Int = when (keyboardSkin) {
    KeyboardSkin.Classic -> if (classicKeyBorders) Color.TRANSPARENT else barColor
    KeyboardSkin.Material,
    KeyboardSkin.Hyper -> Color.TRANSPARENT
}

fun Theme.keyboardPanelColor(keyBorder: Boolean): Int =
    if (keyBorder) backgroundColor else keyboardColor
