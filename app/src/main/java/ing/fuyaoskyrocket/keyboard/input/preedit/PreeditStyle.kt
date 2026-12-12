// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.preedit

import android.graphics.Color
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardForeground
import ing.fuyaoskyrocket.keyboard.input.keyboard.GlassRole
import ing.fuyaoskyrocket.keyboard.input.keyboard.frostedSurface
import kotlin.math.roundToInt

enum class PreeditBackground(override val stringRes: Int) : ManagedPreferenceEnum {
    Theme(R.string.preedit_theme),
    Light(R.string.preedit_light),
    Dark(R.string.preedit_dark),
    None(R.string.preedit_none)
}

internal data class PreeditStyle(
    val background: PreeditBackground,
    val transparency: Int,
    val radiusDp: Int,
    val fontSp: Int,
    val horizontalDp: Int,
    val verticalDp: Int
) {
    companion object {
        val transparencyRange = 0..100
        val radiusRange = 0..48
        val fontRange = 10..32
        val horizontalRange = 0..32
        val verticalRange = 0..20
    }

    val alpha: Int get() = if (background == PreeditBackground.None) 0
        else ((100 - transparency.coerceIn(transparencyRange)) * 255f / 100).roundToInt()

    fun surface(theme: Theme): Int = when (background) {
        PreeditBackground.Light -> Color.WHITE
        PreeditBackground.Dark -> 0xff202124.toInt()
        else -> theme.popupBackgroundColor or Color.BLACK
    }

    fun ink(theme: Theme) = keyboardForeground(surface(theme), theme.popupTextColor or Color.BLACK)
}

internal fun Theme.preeditDefaultTransparency() =
    ((255 - Color.alpha(frostedSurface(popupBackgroundColor or Color.BLACK, GlassRole.Popup))) * 100f / 255).roundToInt()

internal fun AppPrefs.Keyboard.preeditStyle(theme: Theme) = PreeditStyle(
    preeditBackground.getValue(),
    preeditTransparency.getValue().takeIf { it in PreeditStyle.transparencyRange }
        ?: theme.preeditDefaultTransparency(),
    preeditRadius.getValue().coerceIn(PreeditStyle.radiusRange),
    preeditFontSize.getValue().coerceIn(PreeditStyle.fontRange),
    preeditHorizontalPadding.getValue().coerceIn(PreeditStyle.horizontalRange),
    preeditVerticalPadding.getValue().coerceIn(PreeditStyle.verticalRange)
)
