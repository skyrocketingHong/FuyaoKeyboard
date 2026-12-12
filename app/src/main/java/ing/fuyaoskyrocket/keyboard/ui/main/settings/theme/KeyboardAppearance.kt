/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.RadioButton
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
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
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
    val current = palette.getValue()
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
    SectionHeader(stringResource(R.string.panel_colors)) {
        Text(stringResource(current.stringRes), style = MiuixTheme.textStyles.body2)
    }
    SettingsGroup {
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup().padding(8.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            GboardPalette.entries.forEach { item ->
                if (skin != KeyboardSkin.Material || item != GboardPalette.Original) {
                    val selected = current == item
                    val color = item.swatchColor?.let(::Color) ?: MiuixTheme.colorScheme.primary
                    val label = stringResource(item.stringRes)
                    Box(Modifier.size(50.dp).selectable(selected, role = Role.RadioButton) {
                        palette.setValue(item)
                    }.semantics { contentDescription = label }.padding(3.dp)
                        .then(if (selected) Modifier.border(2.dp, MiuixTheme.colorScheme.primary, CircleShape)
                            else Modifier).padding(5.dp).background(color, CircleShape),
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
                keyVerticalMargin, textEditingButtonRadius, clipboardEntryRadius) +
                if (current == GboardPalette.Original) listOf(followSystemDayNightTheme, lightModeTheme, darkModeTheme)
                else emptyList()
        }
        KeyboardSkin.Material -> listOf(prefs.materialKeyBorders)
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
        if (transparent) {
            NumberSetting(stringResource(R.string.panel_transparency),
                100 - hyperPanelOpacity.getValue().coerceIn(0, 99), 32, 1, 100, "%") {
                hyperPanelOpacity.setValue(100 - it)
            }
            NumberSetting(stringResource(R.string.hyper_blur_radius), hyperBlurRadius.getValue(),
                32, 1, 160, "dp", onChange = hyperBlurRadius::setValue)
        }
        NumberSetting(stringResource(R.string.hyper_panel_radius), hyperPanelRadius.getValue(),
            0, 0, 96, "dp", onChange = hyperPanelRadius::setValue)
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
        if (theme.skin.getValue() == KeyboardSkin.Material) {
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
