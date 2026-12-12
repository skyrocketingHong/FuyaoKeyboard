/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.theme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedSettings
import ing.fuyaoskyrocket.keyboard.data.prefs.NumberSetting
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision
import ing.fuyaoskyrocket.keyboard.data.theme.GboardPalette
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.theme.ThemePrefs.PunctuationPosition
import ing.fuyaoskyrocket.keyboard.input.keyboard.SwipeSymbolDirection
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ThemeOptions(openClassic: () -> Unit) {
    val prefs = ThemeManager.prefs
    rememberPreferenceRevision(prefs)
    val skin = prefs.skin.getValue()
    val palette = prefs.palette(skin)
    val current = palette.getValue().takeIf(skin::supports) ?: skin.defaultPalette
    SectionHeader(stringResource(R.string.panel_shape))
    SettingsGroup {
        Column(Modifier.selectableGroup()) {
            KeyboardSkin.entries.forEach { option ->
                RadioButtonPreference(
                    title = stringResource(option.stringRes), selected = option == skin,
                    onClick = { prefs.skin.setValue(option) }
                )
            }
        }
    }
    val keyboard = AppPrefs.getInstance().keyboard
    ManagedSettings(keyboard, keyboard.managedPreferencesUi.filter { it.key == keyboard.popupOnKeyPress.key })
    SectionHeader(stringResource(R.string.panel_colors)) {
        Text(stringResource(current.stringRes), style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
    SettingsGroup {
        val outline = if (androidx.compose.foundation.isSystemInDarkTheme()) Color.White.copy(alpha = .18f)
            else Color.Black.copy(alpha = .14f)
        val groups = GboardPalette.entries.filter(skin::supports)
            .groupBy { palette ->
                when (palette) {
                    GboardPalette.Original, GboardPalette.Dynamic, GboardPalette.Frost,
                    GboardPalette.AppleGlass -> R.string.palette_adaptive
                    GboardPalette.Material3Light, GboardPalette.Material3Dark, GboardPalette.MaterialLight,
                    GboardPalette.MaterialDark, GboardPalette.GoogleBlueLight, GboardPalette.GoogleBlueDark,
                    GboardPalette.NoBackground -> R.string.palette_modern
                    else -> R.string.palette_solid
                }
            }
        groups.forEach { (heading, options) ->
            Text(stringResource(heading), Modifier.padding(start = 16.dp, top = 10.dp),
                style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            FlowRow(
                modifier = Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                options.forEach { item ->
                    val selected = current == item
                    val color = item.swatchColor?.let(::Color) ?: MiuixTheme.colorScheme.primary
                    val label = stringResource(item.stringRes)
                    Box(Modifier.size(50.dp).selectable(selected, role = Role.RadioButton) {
                        palette.setValue(item)
                    }.semantics { contentDescription = label }.padding(3.dp)
                        .then(if (selected) Modifier.border(2.dp, MiuixTheme.colorScheme.primary, CircleShape)
                            else Modifier).padding(5.dp).background(color, CircleShape)
                        .border(1.dp, outline, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        if (item == GboardPalette.Original || item == GboardPalette.Dynamic) {
                            Icon(painterResource(if (item == GboardPalette.Original) R.drawable.gb_key_undo
                                else R.drawable.gb_key_palette), null, Modifier.size(20.dp),
                                tint = MiuixTheme.colorScheme.onPrimary)
                        }
                    }
                }
            }
        }
        if (skin == KeyboardSkin.Classic) {
            SettingsAction(R.string.keyboard_skin_classic_themes) { openClassic() }
        }
    }
    val options = when (skin) {
        KeyboardSkin.Classic -> with(prefs) {
            listOf(keyBorder, keyBorderStroke, keyShadow, keyRippleEffect, keyRadius, keyHorizontalMargin,
                keyVerticalMargin) +
                if (current == GboardPalette.Original) listOf(followSystemDayNightTheme, lightModeTheme, darkModeTheme)
                else emptyList()
        }
        KeyboardSkin.Material -> if (current == GboardPalette.NoBackground) emptyList() else listOf(prefs.materialKeyBorders)
        KeyboardSkin.Apple -> emptyList()
    }.map { it.key }
    ManagedSettings(prefs, prefs.managedPreferencesUi.filter { it.key in options })
}

@Composable
internal fun BackgroundOptions(openDiagnostics: () -> Unit) = with(ThemeManager.prefs) {
    rememberPreferenceRevision(this)
    val transparent = blurKeyboard.getValue()
    SettingsGroup {
        SwitchPreference(
            title = stringResource(R.string.transparent_keyboard),
            summary = stringResource(R.string.transparent_summary),
            checked = transparent, onCheckedChange = blurKeyboard::setValue
        )
        AnimatedVisibility(transparent, enter = expandVertically(tween(220)), exit = shrinkVertically(tween(160))) {
            Column {
                NumberSetting(stringResource(R.string.panel_transparency),
                    100 - hyperPanelOpacity.getValue().coerceIn(0, 99), 100 - hyperPanelOpacity.defaultValue, 1, 100, "%") {
                    hyperPanelOpacity.setValue(100 - it)
                }
                NumberSetting(stringResource(R.string.hyper_blur_radius), hyperBlurRadius.getValue(),
                    hyperBlurRadius.defaultValue, 1, 160, "dp", onChange = hyperBlurRadius::setValue)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0, 16, 24, 32).forEach { radius ->
                TextButton(
                    text = stringResource(R.string.radius_preset, radius),
                    onClick = { hyperPanelRadius.setValue(radius) }, modifier = Modifier.weight(1f),
                    colors = if (hyperPanelRadius.getValue() == radius)
                        ButtonDefaults.textButtonColorsPrimary()
                    else ButtonDefaults.textButtonColors()
                )
            }
        }
        NumberSetting(stringResource(R.string.hyper_panel_radius), hyperPanelRadius.getValue(),
            hyperPanelRadius.defaultValue, 0, 96, "dp", onChange = hyperPanelRadius::setValue)
    }
    SettingsGroup {
        SettingsAction(R.string.rime_hyperos_diagnostics, onClick = openDiagnostics)
    }
}

@Composable
internal fun RichSymbolsOptions() {
    val prefs = AppPrefs.getInstance().keyboard
    val theme = ThemeManager.prefs
    rememberPreferenceRevision(prefs)
    rememberPreferenceRevision(theme)
    val direction = prefs.swipeSymbolDirection.getValue()
    val rich = direction == SwipeSymbolDirection.FuyaoKey
    SettingsGroup {
        SwitchPreference(
            title = stringResource(R.string.swipe_fuyao_key),
            summary = stringResource(R.string.swipe_details),
            checked = rich,
            onCheckedChange = { on ->
                prefs.swipeSymbolDirection.setValue(
                    if (on) SwipeSymbolDirection.FuyaoKey else SwipeSymbolDirection.Disabled
                )
            }
        )
        if (!rich) {
            val modes = SwipeSymbolDirection.entries.filterNot { it == SwipeSymbolDirection.FuyaoKey }
            OverlayDropdownPreference(
                title = stringResource(R.string.swipe_symbol_behavior),
                items = modes.map { stringResource(it.stringRes) },
                selectedIndex = modes.indexOf(direction).coerceAtLeast(0),
                onSelectedIndexChange = { prefs.swipeSymbolDirection.setValue(modes[it]) }
            )
        }
    }
    if (direction != SwipeSymbolDirection.Disabled) {
        if (theme.skin.getValue() != KeyboardSkin.Classic) {
            SettingsGroup {
                SwitchPreference(
                    title = stringResource(R.string.symbol_hints),
                    checked = theme.punctuationPosition.getValue() != PunctuationPosition.None,
                    onCheckedChange = { show ->
                        theme.punctuationPosition.setValue(if (show) PunctuationPosition.TopRight else PunctuationPosition.None)
                    }
                )
            }
        } else {
            ManagedSettings(theme, theme.managedPreferencesUi.filter { it.key == theme.punctuationPosition.key })
        }
    }
}
