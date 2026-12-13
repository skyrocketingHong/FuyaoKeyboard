// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.data.theme

import android.graphics.Color
import androidx.core.graphics.ColorUtils
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum
import ing.fuyaoskyrocket.keyboard.utils.alpha
import ing.fuyaoskyrocket.keyboard.utils.appContext

enum class GboardProStyle(override val stringRes: Int) : ManagedPreferenceEnum {
    Expressive(R.string.pro_expressive), LiquidGlass(R.string.pro_liquid),
    Glassmorphism(R.string.pro_glass), Nothing(R.string.pro_nothing);

    val usesPalette get() = this == Expressive || this == LiquidGlass
}

internal val Theme.proStyle: GboardProStyle?
    get() = (this as? Theme.Monet)?.proStyle

internal data class ProColors(
    val panel: Int, val key: Int, val secondary: Int, val ink: Int, val minor: Int,
    val accent: Int, val container: Int, val onContainer: Int, val pressed: Int
)

/** Resolve system roles once when constructing a skin. Never sample another application. */
private fun dynamicColors(dark: Boolean, style: GboardProStyle): ProColors {
    val accent = appContext.getColor(if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600)
    val container = appContext.getColor(if (dark) android.R.color.system_accent1_800 else android.R.color.system_accent1_100)
    val white = appContext.getColor(android.R.color.system_neutral1_50)
    val black = appContext.getColor(android.R.color.system_neutral1_900)
    val high = appContext.getColor(android.R.color.system_neutral1_800)
    val low = appContext.getColor(android.R.color.system_neutral1_100)
    val light = appContext.getColor(android.R.color.system_neutral1_10)
    fun mix(a: Int, b: Int, ratio: Float) = ColorUtils.blendARGB(a, b, ratio)
    fun shade(base: Int, neutral: Int, ratio: Float, tint: Float) = mix(mix(base, neutral, ratio), container, tint)
    if (style == GboardProStyle.Glassmorphism) {
        val colors = if (dark) GboardProSpec.GlassDark else GboardProSpec.GlassLight
        return colors.copy(accent = accent, container = container.alpha(if (dark) .72f else .78f),
            onContainer = if (dark) white else black, pressed = accent.alpha(if (dark) .24f else .18f))
    }
    if (style == GboardProStyle.LiquidGlass) return if (dark) ProColors(
        mix(0xff121318.toInt(), black, .5f), mix(0xff1a1d2a.toInt(), high, .5f),
        mix(0xff232738.toInt(), container, .36f), mix(0xfff5f7ff.toInt(), white, .4f),
        mix(0xffb0b8d0.toInt(), appContext.getColor(android.R.color.system_accent1_100), .32f),
        accent, container, white, accent.alpha(.22f)
    ) else ProColors(
        mix(0xffefeff6.toInt(), white, .45f), mix(0xfff7f8fd.toInt(), light, .45f),
        mix(0xffe8ebf8.toInt(), container, .42f), mix(0xff0e1224.toInt(), black, .45f),
        mix(0xff525a70.toInt(), high, .25f), accent, mix(0xffe3e7fc.toInt(), container, .55f),
        black, accent.alpha(.16f)
    )
    return if (dark) ProColors(
        shade(0xff111311.toInt(), black, .55f, .08f), shade(0xff1b1f19.toInt(), high, .5f, .16f),
        shade(0xff252b22.toInt(), high, .4f, .22f), mix(0xffe5e4e9.toInt(), white, .55f),
        mix(0xffc4c6d0.toInt(), low, .35f), accent, container, white, accent.alpha(.18f)
    ) else ProColors(
        mix(0xfff3f5f9.toInt(), light, .55f), Color.WHITE, mix(low, white, .45f),
        mix(0xff1b1c1f.toInt(), black, .6f), mix(0xff5e626c.toInt(), high, .4f),
        accent, container, black, accent.alpha(.14f)
    )
}

internal fun resolveGboardPro(
    base: Theme.Monet, choice: KeyboardPalette, style: GboardProStyle, bordered: Boolean
): Theme.Monet {
    val dark = base.isDark || style == GboardProStyle.Nothing || style.usesPalette && choice == KeyboardPalette.Amoled
    val colors = when {
        style == GboardProStyle.Nothing -> GboardProSpec.Nothing
        style == GboardProStyle.Glassmorphism || choice == KeyboardPalette.Dynamic -> dynamicColors(dark, style)
        choice == KeyboardPalette.Amoled && style == GboardProStyle.Expressive -> GboardProSpec.AmoledFlat
        else -> choice.proColors(dark)
    }
    // Retain previously selected local palettes, including transparent and custom colors.
    if (colors == null) return choice.resolve(base, bordered).copy(skin = KeyboardSkin.Material, proStyle = style)
    val accentInk = keyboardForeground(colors.accent, if (dark) Color.BLACK else Color.WHITE)
    val action = if (style == GboardProStyle.Nothing) colors.accent else colors.container
    val actionInk = keyboardForeground(action, if (style == GboardProStyle.Nothing) Color.WHITE else colors.onContainer)
    val keySurface = ColorUtils.compositeColors(colors.key, colors.panel)
    return base.copy(
        name = "GboardPro-${style.name}-${choice.name}", skin = KeyboardSkin.Material, proStyle = style,
        isDark = dark, backgroundColor = colors.panel, keyboardColor = colors.panel, barColor = colors.panel,
        keyBackgroundColor = colors.key, spaceBarColor = colors.key, keyTextColor = colors.ink,
        altKeyBackgroundColor = colors.secondary, altKeyTextColor = colors.ink,
        accentKeyBackgroundColor = action, accentKeyTextColor = actionInk,
        keyPressHighlightColor = colors.pressed, candidateTextColor = colors.ink,
        candidateCommentColor = colors.minor, candidateLabelColor = colors.minor,
        clipboardEntryColor = keySurface, popupBackgroundColor = keySurface, popupTextColor = colors.ink,
        dividerColor = colors.ink.alpha(.18f), genericActiveBackgroundColor = colors.accent,
        genericActiveForegroundColor = accentInk
    )
}
