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
import ing.fuyaoskyrocket.keyboard.skins.KeyAppearance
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

    // Read the old name before the enum codec has a chance to replace an unknown value.
    init {
        val old = sharedPreferences.all
        if (old["keyboard_skin"] == "Hyper" || !old.containsKey("transparent_keyboard")) {
            val panel = initialPanelSettings(old)
            sharedPreferences.edit {
                if (old["keyboard_skin"] == "Hyper") {
                    putString("keyboard_skin", KeyboardSkin.Classic.name)
                    val previous = old["glass_palette"] as? String
                    putString("classic_palette", previous?.takeUnless { it == "Original" } ?: KeyboardPalette.Frost.name)
                    if (!old.containsKey("key_border")) putBoolean("key_border", true)
                }
                putBoolean("transparent_keyboard", panel.blur)
                putInt("panel_opacity", panel.opacity)
                putInt("panel_radius", panel.radius)
                remove("blur_engine")
                remove("blur_keyboard")
                remove("glass_palette")
            }
        }
    }

    val skin = enumList(R.string.keyboard_skin, "keyboard_skin", KeyboardSkin.Material)
    private fun useClassicSkin() = skin.getValue() == KeyboardSkin.Classic
    private fun useMaterialSkin() = skin.getValue() == KeyboardSkin.Material

    private val classicPalette = enumList(R.string.material_palette, "classic_palette", KeyboardSkin.Classic.defaultPalette)
    private val materialPalette = enumList(R.string.material_palette, "material_palette", KeyboardSkin.Material.defaultPalette)
    private val applePalette = enumList(R.string.material_palette, "apple_palette", KeyboardSkin.Apple.defaultPalette)
    fun palette(style: KeyboardSkin) = when (style) {
        KeyboardSkin.Classic -> classicPalette
        KeyboardSkin.Material -> materialPalette
        KeyboardSkin.Apple -> applePalette
    }

    val proStyle = enumList(R.string.pro_appearance, "gboard_pro_style", GboardProStyle.Expressive)
    val materialKeyBorders = switch(
        R.string.key_border, "material_key_borders", true, enableUiOn = ::useMaterialSkin
    )
    val appleKeyBorders = switch(R.string.key_border, "apple_key_borders", true)

    internal inner class KeyOptions(private val type: KeyboardSkin, prefix: String) {
        private val modern = type != KeyboardSkin.Classic
        private fun spacing(title: Int, name: String) = if (!modern) null else twinInt(
            title, R.string.portrait, name, 100, R.string.landscape, name + "_landscape", 100, 0, 200, "%"
        )
        private val horizontal = spacing(R.string.skin_horizontal, prefix + "horizontal")
        private val vertical = spacing(R.string.skin_vertical, prefix + "vertical")
        private val corners = if (modern) int(R.string.skin_radius_scale, prefix + "corners", 100, 0, 200, "%") else null
        private val icons = int(R.string.skin_icon_scale, prefix + "icons", 100, 60, 160, "%")
        private val opacity = int(R.string.skin_key_opacity, prefix + "key_opacity", 100, 0, 100, "%")
        private val normalWeight = int(R.string.skin_letter_weight, prefix + "letters", type.design.letterWeight, 100, 900, step = 10)
        private val functionWeight = int(R.string.skin_function_weight, prefix + "functions", type.design.functionWeight, 100, 900, step = 10)
        private val shadow = if (modern) switch(R.string.key_shadow, prefix + "shadow", type == KeyboardSkin.Apple) else null
        private val rim = if (modern) switch(R.string.skin_rim, prefix + "rim", true) else null
        private val ripple = if (modern) switch(R.string.key_ripple_effect, prefix + "ripple", false) else null

        fun fields(system: Boolean) = listOfNotNull(horizontal?.first, vertical?.first, corners, icons, opacity,
            normalWeight.takeUnless { system }, functionWeight.takeUnless { system }, shadow,
            rim.takeIf { type == KeyboardSkin.Apple || proStyle.getValue() == GboardProStyle.LiquidGlass ||
                proStyle.getValue() == GboardProStyle.Glassmorphism }, ripple)

        fun snapshot(landscape: Boolean): KeyAppearance {
            fun scale(field: ManagedPreference.PInt?) = (field?.getValue() ?: 100).coerceIn(0, 200) / 100f
            return KeyAppearance(
                scale(if (landscape) horizontal?.second else horizontal?.first),
                scale(if (landscape) vertical?.second else vertical?.first),
                scale(corners), scale(icons).coerceIn(.6f, 1.6f), scale(opacity).coerceAtMost(1f),
                normalWeight.getValue().coerceIn(100, 900), functionWeight.getValue().coerceIn(100, 900),
                shadow?.getValue() == true, rim?.getValue() == true, ripple?.getValue() == true
            )
        }
    }

    private val keyOptions = KeyboardSkin.entries.associateWith { KeyOptions(it, "face_" + it.name.lowercase() + "_") }
    internal fun keys(type: KeyboardSkin) = keyOptions.getValue(type)

    // Keep the original keys for Classic. Seed the independent Pro panel once,
    // without overwriting an existing radius or a later explicit zero.
    init {
        val saved = sharedPreferences.all
        if ("gboard_pro_transparent_keyboard" !in saved) {
            sharedPreferences.edit {
                putBoolean("gboard_pro_transparent_keyboard", saved["transparent_keyboard"] == true)
                for (key in listOf("panel_opacity", "hyper_blur_radius", "panel_radius")) {
                    val value = saved[key] as? Int ?: continue
                    if (key == "panel_radius" && value == 0 && saved["keyboard_skin"] != "Material") continue
                    if ("gboard_pro_$key" !in saved) putInt("gboard_pro_$key", value)
                }
            }
        }
    }
    private inner class Panel(prefix: String, defaults: PanelDefaults) {
        val enabled = switch(R.string.transparent_keyboard, prefix + "transparent_keyboard", defaults.transparent)
        val blur = int(R.string.hyper_blur_radius, prefix + "hyper_blur_radius", defaults.blurDp, 1, 160, "dp")
        val opacity = int(R.string.hyper_panel_opacity, prefix + "panel_opacity", defaults.opacity, 0, 99, "%")
        val radius = int(R.string.hyper_panel_radius, prefix + "panel_radius", defaults.radiusDp, 0, 96, "dp")
    }
    private val standardPanel = Panel("", PanelDefaults.Standard)
    private val applePanel = Panel("apple_", PanelDefaults.Apple)
    private val proPanel = Panel("gboard_pro_", PanelDefaults.GboardPro)
    private val panel get() = when (skin.getValue()) {
        KeyboardSkin.Classic -> standardPanel
        KeyboardSkin.Material -> proPanel
        KeyboardSkin.Apple -> applePanel
    }
    val blurKeyboard get() = panel.enabled
    val hyperBlurRadius get() = panel.blur
    val hyperPanelOpacity get() = panel.opacity
    val hyperPanelRadius get() = panel.radius
    val keyShadow = switch(R.string.key_shadow, "key_shadow", true, enableUiOn = {
        useClassicSkin() && keyBorder.getValue() && !keyBorderStroke.getValue()
    })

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
        R.string.key_radius, "key_radius", 4, 0, 96, "dp", enableUiOn = ::useClassicSkin
    )

    val textEditingButtonRadius =
        int(R.string.text_editing_button_radius, "text_editing_button_radius", 8, 0, 96, "dp", enableUiOn = { false })

    val clipboardEntryRadius =
        int(R.string.clipboard_entry_radius, "clipboard_entry_radius", 2, 0, 96, "dp", enableUiOn = { false })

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


internal data class InitialPanel(val blur: Boolean, val opacity: Int, val radius: Int)

internal fun initialPanelSettings(saved: Map<String, *>): InitialPanel {
    val frost = saved["keyboard_skin"] == "Hyper"
    val radius = saved["panel_radius"] as? Int ?: when (saved["keyboard_skin"]) {
        "Hyper" -> saved["hyper_panel_radius"] as? Int ?: 16
        "Classic" -> if (saved["classic_rounded_panel"] == true) 16 else 0
        else -> if (saved["material_rounded_panel"] == true) 16 else 0
    }
    val opacity = saved["panel_opacity"] as? Int
        ?: if (frost) saved["hyper_panel_opacity"] as? Int ?: 78 else 100
    val enabled = (saved["blur_keyboard"] as? Boolean ?: frost) || opacity < 100
    return InitialPanel(enabled, if (opacity >= 100) PanelDefaults.Standard.opacity else opacity.coerceAtLeast(0), radius.coerceIn(0, 96))
}
