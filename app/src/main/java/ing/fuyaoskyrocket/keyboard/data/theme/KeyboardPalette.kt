/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.data.theme

import android.graphics.Color
import androidx.core.graphics.ColorUtils
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum
import ing.fuyaoskyrocket.keyboard.utils.alpha
import ing.fuyaoskyrocket.keyboard.utils.appContext

/**
 * Gboard 18.8.3, port/06-themes/colors-roles.tsv. The two skin variants share label
 * colors but can change panel, toolbar, action, space and popup surfaces independently.
 */
enum class KeyboardPalette(
    override val stringRes: Int,
    private val panel: Long = 0,
    private val borderedBar: Long = 0,
    private val letter: Long = 0,
    private val function: Long = 0,
    private val accent: Long = 0,
    private val label: Long = 0,
    private val hint: Long = 0,
    private val space: Long = 0,
    private val popup: Long = 0,
    private val active: Long = 0,
    private val borderedPanel: Long = panel,
    private val borderedAccent: Long = accent,
    private val borderedPopup: Long = popup,
    private val borderedActive: Long = active,
    private val borderlessBar: Long = panel,
) : ManagedPreferenceEnum {
    BlushLilac(R.string.pro_lilac),
    CottonCandy(R.string.pro_candy),
    SunsetPeach(R.string.pro_peach),
    FreshMint(R.string.pro_mint),
    Ocean(R.string.pro_ocean),
    Amoled(R.string.pro_amoled),
    Original(R.string.theme_original),
    AppleGlass(R.string.palette_apple_glass),
    Frost(R.string.palette_frost),
    Dynamic(R.string.gboard_palette_dynamic),
    Material3Light(R.string.gboard_palette_material3_light,
        0xfff0f4f9, 0xfff0f4f9, 0xffffffff, 0xffe1e3e1, 0xff0b57d0,
        0xff1f1f1f, 0xff444746, 0xffffffff, 0xffffffff, 0xff0b57d0
    ),
    Material3Dark(R.string.gboard_palette_material3_dark,
        0xff1e1f20, 0xff1e1f20, 0xff37393b, 0xff444746, 0xffa8c7fa,
        0xffe3e3e3, 0xffc4c7c5, 0xff444746, 0xff37393b, 0xff135a84
    ),
    MaterialLight(R.string.gboard_palette_material_light,
        0xffe4e7e9, 0xffeceff1, 0xfffbfbfc, 0xffdfe2e4, 0xff4db6ac,
        0xff061d28, 0xb337474f, 0x3337474f, 0xffd9dbdd, 0xff80cbc4,
        borderedAccent = 0xff5cb5ab
    ),
    MaterialDark(R.string.gboard_palette_material_dark,
        0xff21272b, 0xff263238, 0xff404a50, 0xff313c42, 0xff80cbc4,
        0xccffffff, 0x99ffffff, 0x1affffff, 0xff3c474c, 0xff80cbc4,
        borderedAccent = 0xff6eaca8
    ),
    GoogleBlueLight(R.string.gboard_palette_google_blue_light,
        0xfff1f3f4, 0xffe8eaed, 0xffffffff, 0xffccced5, 0xff1a73e8,
        0xff000000, 0x99000000, 0x19000000, 0xfff1f3f4, 0xff1a73e8,
        borderedPanel = 0xffccced5, borderedPopup = 0xffccced5
    ),
    GoogleBlueDark(R.string.gboard_palette_google_blue_dark,
        0xff292e33, 0xff292e33, 0xff484c4f, 0xff373c41, 0xff5e97f6,
        0xffffffff, 0x99ffffff, 0x29ffffff, 0xff292e33, 0xff5e97f6,
        borderedPanel = 0xff373c41, borderedPopup = 0xff373c41
    ),
    Black(R.string.gboard_palette_black,
        0xff373737, 0xff000000, 0xff2e2e2e, 0xff141414, 0xff80cbc4,
        0xffffffff, 0xccffffff, 0x73ffffff, 0xff373737, 0xff26a69a
    ),
    Blue(R.string.gboard_palette_blue,
        0xff0d47a1, 0xff1565c0, 0xff3f80cb, 0xff2771c4, 0xff2196f3,
        0xffffffff, 0xccffffff, 0x73ffffff, 0xff0d47a1, 0xff094cea
    ),
    BlueGrey(R.string.gboard_palette_blue_grey,
        0xff263238, 0xff37474f, 0xff5b686e, 0xff46555c, 0xff78909c,
        0xffffffff, 0xccffffff, 0x73ffffff, 0xff263238, 0xff234256
    ),
    Brown(R.string.gboard_palette_brown,
        0xff3e2723, 0xff4e342e, 0xff6d5853, 0xff5b433e, 0xff8d6e63,
        0xffffffff, 0xccffffff, 0x73ffffff, 0xff3e2723, 0xff68493b
    ),
    Cyan(R.string.gboard_palette_cyan,
        0xff00bcd4, 0xff80deea, 0xfface9f1, 0xff99e4ee, 0xff00acc1,
        0xff333333, 0xcc333333, 0x73ffffff, 0xff00bcd4, 0xff007195
    ),
    DeepPurple(R.string.gboard_palette_deep_purple,
        0xff311b92, 0xff4527a0, 0xff664db1, 0xff5337a7, 0xff9575cd,
        0xffffffff, 0xccffffff, 0x73ffffff, 0xff311b92, 0xff9575cd
    ),
    Green(R.string.gboard_palette_green,
        0xff388e3c, 0xff43a047, 0xff64b168, 0xff51a755, 0xff2d7d32,
        0xffffffff, 0xccffffff, 0x73ffffff, 0xff388e3c, 0xff0d250e
    ),
    LightPink(R.string.gboard_palette_light_pink,
        0xfff48fb1, 0xfff8bbd0, 0xfffad2e0, 0xfff9c8d9, 0xffe36087,
        0xff333333, 0xcc333333, 0x73ffffff, 0xfff48fb1, 0xffb74868
    ),
    Pink(R.string.gboard_palette_pink,
        0xff870d4e, 0xffad1457, 0xffbb3e75, 0xffb32664, 0xfff50057,
        0xffffffff, 0xccffffff, 0x73ffffff, 0xff870d4e, 0xffed0019
    ),
    Red(R.string.gboard_palette_red,
        0xffb71c1c, 0xffc62828, 0xffd04e4e, 0xffca3838, 0xfff44336,
        0xffffffff, 0xccffffff, 0x73ffffff, 0xffb71c1c, 0xffec1310
    ),
    Sand(R.string.gboard_palette_sand,
        0xffac9f98, 0xffdacdc5, 0xfff0ebe7, 0xffe7dfda, 0xffff7276,
        0xff1e1e1e, 0xcc1e1e1e, 0x73ffffff, 0xffac9f98, 0xffff7276,
        borderlessBar = 0xffcdbcb1
    ),
    Teal(R.string.gboard_palette_teal,
        0xff006064, 0xff00695c, 0xff2e8479, 0xff147468, 0xff4db6ac,
        0xffffffff, 0xccffffff, 0x73ffffff, 0xff006064, 0xff168271
    ),
    HoloBlue(R.string.gboard_palette_holo_blue,
        0xff272727, 0xff161616, 0xff5c5c5c, 0xff282828, 0xff003d5c,
        0xffffffff, 0xccffffff, 0x73ffffff, 0xff237a9a, 0xff006699
    ),
    HoloWhite(R.string.gboard_palette_holo_white,
        0xff272727, 0xff161616, 0xff5c5c5c, 0xff282828, 0xff282828,
        0xffffffff, 0xccffffff, 0x73ffffff, 0xffa9a9a9, 0xfff3f3f3
    ),
    AndroidXrLight(R.string.gboard_palette_android_xr_light,
        0xfff0f4f9, 0xfff0f4f9, 0xffffffff, 0xffc2e7ff, 0xffc2e7ff,
        0xff1f1f1f, 0xff444746, 0xffffffff, 0xffffffff, 0xff0b57d0,
        borderedAccent = 0xffa8c7fa
    ),
    AndroidXrDark(R.string.gboard_palette_android_xr_dark,
        0xff1e1f20, 0xff1e1f20, 0xff131314, 0xff004a77, 0xff004a77,
        0xffe3e3e3, 0xffc4c7c5, 0xff37393b, 0xff37393b, 0xff135a84,
        borderedAccent = 0xffa8c7fa, borderedPopup = 0xff131314, borderedActive = 0xff97b5e7
    ),
    // no_background has a dark, borderless variant only. Panel, bar and key fills are clear.
    NoBackground(R.string.gboard_palette_no_background,
        accent = 0xff5e97f6, label = 0xffffffff, hint = 0xccffffff,
        space = 0x73ffffff, popup = 0xff3c474c, active = 0xff5e97f6
    );

    internal val pressedKeys: PressedKeys? by lazy {
        when (this) {
            Dynamic, Original, Frost, AppleGlass, BlushLilac, CottonCandy, SunsetPeach, FreshMint, Ocean, Amoled -> null
            Material3Light -> PressedKeys(0xffdde3ea, 0xffc9cbc9, 0xff0842a0, 0x1f1f1f1f, 0xffdde3ea)
            Material3Dark -> PressedKeys(0xff484a4c, 0xff575959, 0xffd3e3fd, 0x1fe3e3e3, 0xff575959)
            GoogleBlueLight -> PressedKeys(0xffe6e6e6, 0x3dffffff, 0xff185abc, 0x19000000, 0x4c000000)
            GoogleBlueDark -> PressedKeys(0xff5a5e60, 0xff4b4f54, 0xff4285f4, 0x19ffffff, 0x4cffffff)
            MaterialLight -> PressedKeys(0xfff3f5f6, 0xffd3d6d8, 0xff00a39c, 0x1937474f, 0x4737474f)
            MaterialDark -> PressedKeys(0xff596367, 0xff596367, 0xff26a69a, 0x1affffff, 0x31ffffff)
            Blue -> PressedKeys(0xffbcd2ec, 0xffb3cdea, 0xff094cea)
            Teal -> PressedKeys(0xffb6d4d0, 0xffadceca, 0xff168271)
            Green -> PressedKeys(0xffc9e3ca, 0xffc2e0c3, 0xff0d250e)
            Black -> PressedKeys(0xffb6b6b6, 0xffadadad, 0xff26a69a)
            BlueGrey -> PressedKeys(0xffc5cacc, 0xffbec3c6, 0xff234256)
            DeepPurple -> PressedKeys(0xffc9c1e3, 0xffc3b9e0, 0xff311b92)
            Sand -> PressedKeys(0xffc9bdb6, 0xffc9bdb6, 0xffac9f98, 0xffc9bdb6, 0xffc9bdb6)
            Brown -> PressedKeys(0xffccc4c3, 0xffc6bdbb, 0xff68493b)
            Pink -> PressedKeys(0xffe7bbce, 0xffe4b3c8, 0xffed0019)
            Red -> PressedKeys(0xffeec1c1, 0xffecb9b9, 0xffec1310)
            Cyan -> PressedKeys(0xffe2f7fa, 0xffdbf5f9, 0xff007195)
            LightPink -> PressedKeys(0xfffdeff4, 0xfffdecf1, 0xffb74868)
            HoloBlue -> PressedKeys(0xff006699, 0xff006699, 0xff006699, 0xff006699, 0xceffffff)
            HoloWhite -> PressedKeys(0xffbcbcbc, 0xffb4b4b4, 0xffb4b4b4)
            AndroidXrLight -> PressedKeys(0xffffffff, 0xffc2e7ff, 0xffaed6f1, 0x1f1f1f1f, 0xffdde3ea, 0xffa8c7fa)
            AndroidXrDark -> PressedKeys(0xff131314, 0xff004a77, 0xff135a84, 0x1fe3e3e3, 0xff484a4c, 0xffa8c7fa)
            NoBackground -> PressedKeys(0xa6ffffff, 0xa6ffffff, 0xff4285f4)
        }
    }

    internal val proOnly get() = proColors(false) != null

    internal fun proColors(dark: Boolean): ProColors? = with(GboardProSpec) {
        when (this@KeyboardPalette) {
            KeyboardPalette.BlushLilac -> if (dark) BlushLilacDark else BlushLilacLight
            KeyboardPalette.CottonCandy -> if (dark) CottonCandyDark else CottonCandyLight
            KeyboardPalette.SunsetPeach -> if (dark) SunsetPeachDark else SunsetPeachLight
            KeyboardPalette.FreshMint -> if (dark) FreshMintDark else FreshMintLight
            KeyboardPalette.Ocean -> if (dark) OceanDark else OceanLight
            KeyboardPalette.Amoled -> GboardProSpec.Amoled
            else -> null
        }
    }

    val swatchColor: Int?
        get() = proColors(false)?.let { if (this == Amoled) it.panel else it.accent } ?: when (this) {
            Dynamic, Original -> null
            Frost -> AdaptiveColors.FrostLight.accent
            AppleGlass -> AdaptiveColors.AppleLight.accent
            else -> borderedBar.toInt()
        }

    /** The accent half of a two-tone swatch. Null when the palette has no fixed pair to show. */
    val swatchAccentColor: Int?
        get() = proColors(false)?.accent ?: when (this) {
            Dynamic, Original, NoBackground -> null
            Frost -> AdaptiveColors.FrostLight.accent
            AppleGlass -> AdaptiveColors.AppleLight.accent
            else -> accent.toInt()
        }

    fun resolve(dynamicTheme: Theme.Monet, bordered: Boolean): Theme.Monet {
        if (this == Frost || this == AppleGlass) return adaptivePalette(dynamicTheme)
        if (this == Dynamic || this == Original) return dynamicTheme.dynamicPalette()
        val surface = (if (bordered) borderedPanel else panel).toInt()
        // Without blur the app behind a clear keyboard can be pure white. Use one neutral
        // scrim for the whole panel and evaluate contrast against that brightest case.
        val backdrop = if (this == NoBackground) 0xa6000000.toInt() else surface
        val base = ColorUtils.compositeColors(backdrop, Color.WHITE)
        val ink = keyboardForeground(base, label.toInt())
        val bar = readableSurface((if (bordered) borderedBar else borderlessBar).toInt(), base, ink)
        val key = readableSurface(letter.toInt(), base, ink)
        val actionKey = readableSurface(function.toInt(), base, ink)
        val primary = (if (bordered) borderedAccent else accent).toInt()
        val popupSurface = (if (bordered) borderedPopup else popup).toInt()
        val selected = (if (bordered) borderedActive else active).toInt()
        val hintInk = hint.toInt().takeIf { color ->
            ColorUtils.calculateContrast(color, base) >= 4.5 &&
                ColorUtils.calculateContrast(color, ColorUtils.compositeColors(bar, base)) >= 4.5 &&
                ColorUtils.calculateContrast(color, ColorUtils.compositeColors(key, base)) >= 4.5
        } ?: ink
        return dynamicTheme.copy(
            name = "Gboard-$name",
            skin = KeyboardSkin.Material,
            isDark = ColorUtils.calculateLuminance(ink) > ColorUtils.calculateLuminance(base),
            backgroundColor = backdrop,
            barColor = bar,
            keyboardColor = surface,
            keyBackgroundColor = key,
            keyTextColor = ink,
            candidateTextColor = ink,
            candidateLabelColor = ink,
            candidateCommentColor = hintInk,
            altKeyBackgroundColor = actionKey,
            altKeyTextColor = ink,
            accentKeyBackgroundColor = primary,
            accentKeyTextColor = keyboardForeground(primary, ink),
            keyPressHighlightColor = ink.alpha(0.12f),
            popupBackgroundColor = popupSurface,
            popupTextColor = keyboardForeground(popupSurface, ink),
            spaceBarColor = when {
                this == NoBackground -> readableSurface(space.toInt(), base, ink)
                bordered -> key
                else -> readableSurface(ColorUtils.compositeColors(space.toInt(), base), base, ink)
            },
            dividerColor = ink.alpha(0.18f),
            clipboardEntryColor = if (this == NoBackground) popupSurface else key,
            genericActiveBackgroundColor = selected,
            genericActiveForegroundColor = keyboardForeground(selected, ink),
        )
    }

    private fun Theme.Monet.dynamicPalette(): Theme.Monet {
        // ThemeMonet already supplies surface_container, on_surface, on_surface_variant,
        // primary and on_primary. Use the dedicated Gboard roles for the other surfaces.
        val key = appContext.getColor(
            if (isDark) android.R.color.system_surface_bright_dark
            else android.R.color.system_surface_container_lowest_light
        )
        val onSecondary = appContext.getColor(
            if (isDark) android.R.color.system_on_secondary_container_dark
            else android.R.color.system_on_secondary_container_light
        )
        val divider = appContext.getColor(
            if (isDark) android.R.color.system_outline_variant_dark
            else android.R.color.system_outline_variant_light
        )
        return copy(
            skin = KeyboardSkin.Material,
            barColor = backgroundColor,
            keyBackgroundColor = key,
            spaceBarColor = key,
            popupBackgroundColor = key,
            clipboardEntryColor = key,
            accentKeyBackgroundColor = altKeyBackgroundColor,
            accentKeyTextColor = onSecondary,
            altKeyTextColor = onSecondary,
            keyPressHighlightColor = keyTextColor.alpha(0.12f),
            dividerColor = divider,
        )
    }

    // Preserve the supplied surface when possible. Shared labels must remain legible even
    // on presets whose original tinted keys or translucent spacebar have low contrast.
    private fun readableSurface(key: Int, panel: Int, ink: Int): Int {
        fun readable(fill: Int) = ColorUtils.calculateContrast(ink, ColorUtils.compositeColors(fill, panel)) >= 4.5
        if (readable(key)) return key
        val target = if (Color.alpha(key) == 255) panel else key.alpha(0f)
        for (step in 1..9) {
            val adjusted = ColorUtils.blendARGB(key, target, step / 10f)
            if (readable(adjusted)) return adjusted
        }
        return target
    }
}


internal class PressedKeys(
    val letter: Long,
    val function: Long,
    val action: Long,
    val borderless: Long = 0xa6ffffff,
    val space: Long = 0xceffffff,
    val borderedAction: Long = action
)

internal fun keyboardForeground(surface: Int, preferred: Int): Int {
    val opaque = surface or Color.BLACK
    return when {
        ColorUtils.calculateContrast(preferred, opaque) >= 4.5 -> preferred
        ColorUtils.calculateContrast(Color.WHITE, opaque) >= 4.5 -> Color.WHITE
        else -> Color.BLACK
    }
}

private fun KeyboardPalette.adaptivePalette(dynamicTheme: Theme.Monet): Theme.Monet {
    val apple = this == KeyboardPalette.AppleGlass
    val colors = when {
        apple && dynamicTheme.isDark -> AdaptiveColors.AppleDark
        apple -> AdaptiveColors.AppleLight
        dynamicTheme.isDark -> AdaptiveColors.FrostDark
        else -> AdaptiveColors.FrostLight
    }
    return dynamicTheme.copy(
        name = name, skin = if (apple) KeyboardSkin.Apple else KeyboardSkin.Material,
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
        spaceBarColor = if (apple) colors.key else colors.secondaryKey,
        dividerColor = colors.divider,
        clipboardEntryColor = colors.key,
        genericActiveBackgroundColor = colors.accent,
        genericActiveForegroundColor = colors.onAccent,
    )
}

private data class AdaptiveColors(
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
        val AppleLight = AdaptiveColors(
            0xffd9dee6.toInt(), Color.WHITE, 0xfff7f9fc.toInt(), 0xff14161a.toInt(),
            0xff484d57.toInt(), 0xff005bc4.toInt(), Color.WHITE, 0xffb8bec7.toInt(),
        )
        val AppleDark = AdaptiveColors(
            PanelDefaults.Apple.darkBase, 0xff414348.toInt(), 0xff383a3f.toInt(), Color.WHITE,
            0xffc6c9d0.toInt(), 0xffadd2ff.toInt(), 0xff002e64.toInt(), 0xff52545c.toInt(),
        )
        val FrostLight = AdaptiveColors(
            0xffe7edf2.toInt(), 0xfff7fafc.toInt(), 0xffd5e0e8.toInt(), 0xff182932.toInt(),
            0xff334a57.toInt(), 0xff295867.toInt(), 0xfff5fbff.toInt(), 0xff96aeb7.toInt(),
        )
        val FrostDark = AdaptiveColors(
            0xff1e2931.toInt(), 0xff30414b.toInt(), 0xff3f535f.toInt(), 0xffedf5f8.toInt(),
            0xffc1d4dc.toInt(), 0xff9bd0db.toInt(), 0xff172e34.toInt(), 0xff516a75.toInt(),
        )
    }
}
