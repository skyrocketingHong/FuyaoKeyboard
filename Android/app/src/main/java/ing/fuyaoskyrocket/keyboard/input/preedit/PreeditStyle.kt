// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.preedit

import android.graphics.Color
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardForeground
import ing.fuyaoskyrocket.keyboard.data.theme.hasKeyBorders
import ing.fuyaoskyrocket.keyboard.data.theme.keyboardPanelColor
import kotlin.math.roundToInt

enum class PreeditMode(override val stringRes: Int) : ManagedPreferenceEnum {
    Floating(R.string.preedit_floating),
    Integrated(R.string.preedit_integrated)
}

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
    val verticalDp: Int,
    val mode: PreeditMode = PreeditMode.Floating,
    val blurDp: Int = 24,
    val insetDp: Int = 8
) {
    companion object {
        val blurRange = 0..96
        val transparencyRange = 0..100
        val radiusRange = 0..48
        val fontRange = 10..32
        val insetRange = 0..72
        val horizontalRange = 0..32
        val verticalRange = 0..20
    }

    val integrated get() = mode == PreeditMode.Integrated
    val localBlurDp get() = if (integrated || background == PreeditBackground.None) 0 else blurDp.coerceIn(blurRange)
    val alpha: Int get() = if (integrated || background == PreeditBackground.None) 0
        else ((100 - transparency.coerceIn(transparencyRange)) * 255f / 100).roundToInt()

    fun surface(theme: Theme): Int = if (integrated) theme.keyboardPanelColor(theme.hasKeyBorders) else when (background) {
        PreeditBackground.Light -> Color.WHITE
        PreeditBackground.Dark -> 0xff202124.toInt()
        else -> theme.popupBackgroundColor or Color.BLACK
    }

    fun ink(theme: Theme) = keyboardForeground(surface(theme),
        (if (integrated) theme.candidateTextColor else theme.popupTextColor) or Color.BLACK)
}

internal fun Theme.preeditDefaultTransparency() = if (isDark) 12 else 16

internal fun AppPrefs.Keyboard.preeditStyle(theme: Theme) = PreeditStyle(
    preeditBackground.getValue(),
    preeditTransparency.getValue().takeIf { it in PreeditStyle.transparencyRange }
        ?: theme.preeditDefaultTransparency(),
    preeditRadius.getValue().coerceIn(PreeditStyle.radiusRange),
    preeditFontSize.getValue().coerceIn(PreeditStyle.fontRange),
    preeditHorizontalPadding.getValue().coerceIn(PreeditStyle.horizontalRange),
    preeditVerticalPadding.getValue().coerceIn(PreeditStyle.verticalRange),
    preeditMode.getValue(),
    preeditBlurRadius.getValue().coerceIn(PreeditStyle.blurRange),
    preeditInset.getValue().coerceIn(PreeditStyle.insetRange)
)

/** Leave room for at least one glyph and the caret after the text padding. */
internal fun PreeditStyle.sideMargin(width: Int, density: Float, scaledFontPx: Float): Int {
    val reserved = (scaledFontPx + (2 * horizontalDp + 4) * density).roundToInt()
    return (insetDp * density).roundToInt().coerceIn(0, ((width - reserved) / 2).coerceAtLeast(0))
}
