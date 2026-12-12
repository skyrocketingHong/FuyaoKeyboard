/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2023 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.data.theme

import android.content.SharedPreferences
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.content.edit
import ing.fuyaoskyrocket.keyboard.BuildConfig
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceCategory
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum

class ThemePrefs(sharedPreferences: SharedPreferences) :
    ManagedPreferenceCategory(R.string.theme, sharedPreferences) {

    private fun themePreference(
        @StringRes
        title: Int,
        key: String,
        defaultValue: Theme,
        enableUiOn: (() -> Boolean)? = null
    ): ManagedThemePreference {
        val pref = ManagedThemePreference(sharedPreferences, key, defaultValue)
        val ui = ManagedThemePreferenceUi(title, key, enableUiOn)
        pref.register()
        ui.registerUi()
        return pref
    }

    // The persisted enum names are unchanged. Defaults apply only to new or invalid values.
    val skin = enumList(R.string.keyboard_skin, "keyboard_skin", KeyboardSkin.Material)

    private fun useClassicSkin() = skin.getValue() == KeyboardSkin.Classic
    private fun useMaterialSkin() = skin.getValue() == KeyboardSkin.Material
    private fun useHyperSkin() = skin.getValue() == KeyboardSkin.Hyper

    val classicRoundedPanel = switch(
        R.string.rounded_keyboard_panel, "classic_rounded_panel", false, enableUiOn = ::useClassicSkin
    )
    val materialPalette = enumList(
        R.string.material_palette, "material_palette", GboardPalette.Dynamic, ::useMaterialSkin
    )
    val materialKeyBorders = switch(
        R.string.key_border, "material_key_borders", false, enableUiOn = ::useMaterialSkin
    )
    val materialRoundedPanel = switch(
        R.string.rounded_keyboard_panel, "material_rounded_panel", false, enableUiOn = ::useMaterialSkin
    )
    val hyperBlurRadius = int(
        R.string.hyper_blur_radius, "hyper_blur_radius", 32, 0, 80, "dp", enableUiOn = ::useHyperSkin
    )
    val hyperPanelOpacity = int(
        R.string.hyper_panel_opacity, "hyper_panel_opacity", 78, 78, 100, "%", enableUiOn = ::useHyperSkin
    )
    val hyperPanelRadius = int(
        R.string.hyper_panel_radius, "hyper_panel_radius", 16, 0, 36, "dp", enableUiOn = ::useHyperSkin
    )

    val keyBorder = switch(
        R.string.key_border, "key_border", false, enableUiOn = ::useClassicSkin
    )

    val keyBorderStroke = switch(
        R.string.key_border_stroke, "key_border_stroke", false,
        enableUiOn = { useClassicSkin() && keyBorder.getValue() }
    )

    val keyRippleEffect = switch(
        R.string.key_ripple_effect, "key_ripple_effect", false, enableUiOn = ::useClassicSkin
    )

    val keyHorizontalMargin: ManagedPreference.PInt
    val keyHorizontalMarginLandscape: ManagedPreference.PInt

    init {
        val (primary, secondary) = twinInt(
            R.string.key_horizontal_margin,
            R.string.portrait,
            "key_horizontal_margin",
            3,
            R.string.landscape,
            "key_horizontal_margin_landscape",
            3,
            0,
            24,
            "dp"
        )
        keyHorizontalMargin = primary
        keyHorizontalMarginLandscape = secondary
    }

    val keyVerticalMargin: ManagedPreference.PInt
    val keyVerticalMarginLandscape: ManagedPreference.PInt

    init {
        val (primary, secondary) = twinInt(
            R.string.key_vertical_margin,
            R.string.portrait,
            "key_vertical_margin",
            7,
            R.string.landscape,
            "key_vertical_margin_landscape",
            4,
            0,
            24,
            "dp"
        )
        keyVerticalMargin = primary
        keyVerticalMarginLandscape = secondary
    }

    val keyRadius = int(
        R.string.key_radius, "key_radius", 4, 0, 48, "dp", enableUiOn = ::useClassicSkin
    )

    val textEditingButtonRadius =
        int(R.string.text_editing_button_radius, "text_editing_button_radius", 8, 0, 48, "dp")

    val clipboardEntryRadius =
        int(R.string.clipboard_entry_radius, "clipboard_entry_radius", 2, 0, 48, "dp")

    enum class PunctuationPosition(override val stringRes: Int) : ManagedPreferenceEnum {
        None(R.string.punctuation_pos_none),
        Bottom(R.string.punctuation_pos_bottom),
        TopRight(R.string.punctuation_pos_top_right);
    }

    val punctuationPosition = enumList(
        R.string.punctuation_position,
        "punctuation_position",
        PunctuationPosition.Bottom
    )

    enum class NavbarBackground(override val stringRes: Int) : ManagedPreferenceEnum {
        None(R.string.navbar_bkg_none),
        ColorOnly(R.string.navbar_bkg_color_only),
        Full(R.string.navbar_bkg_full);
    }

    val navbarBackground = enumList(
        R.string.navbar_background,
        "navbar_background",
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) NavbarBackground.Full else NavbarBackground.ColorOnly,
        // 35+ forces edge to edge
        enableUiOn = { Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM }
    ).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            sharedPreferences.edit {
                remove(this@apply.key)
            }
        }
    }

    /**
     * When [followSystemDayNightTheme] is disabled, this theme is used.
     * This is effectively an internal preference which does not need UI.
     */
    val normalModeTheme = ManagedThemePreference(
        sharedPreferences, "normal_mode_theme", ThemeManager.DefaultTheme
    ).also {
        it.register()
    }

    val followSystemDayNightTheme = switch(
        R.string.follow_system_day_night_theme,
        "follow_system_dark_mode",
        true,
        summary = R.string.follow_system_day_night_theme_summary,
        enableUiOn = ::useClassicSkin,
    )

    val lightModeTheme = themePreference(
        R.string.light_mode_theme,
        "light_mode_theme",
        if (BuildConfig.DEBUG) ThemePreset.MaterialLight else ThemePreset.PixelLight,
        enableUiOn = {
            useClassicSkin() && followSystemDayNightTheme.getValue()
        })

    val darkModeTheme = themePreference(
        R.string.dark_mode_theme,
        "dark_mode_theme",
        if (BuildConfig.DEBUG) ThemePreset.MaterialDark else ThemePreset.PixelDark,
        enableUiOn = {
            useClassicSkin() && followSystemDayNightTheme.getValue()
        })

    val dayNightModePrefNames = setOf(
        followSystemDayNightTheme.key,
        lightModeTheme.key,
        darkModeTheme.key
    )
}
