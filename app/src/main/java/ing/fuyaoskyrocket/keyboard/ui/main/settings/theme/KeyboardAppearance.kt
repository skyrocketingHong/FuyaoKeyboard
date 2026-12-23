/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.theme

import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedSettings
import ing.fuyaoskyrocket.keyboard.data.prefs.NumberSetting
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsDestination
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardPalette
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.theme.ThemePrefs.PunctuationPosition
import ing.fuyaoskyrocket.keyboard.input.keyboard.SwipeSymbolDirection
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader

@Composable
internal fun ThemeOptions(openClassic: () -> Unit) {
    val prefs = ThemeManager.prefs
    rememberPreferenceRevision(prefs)
    val skin = prefs.skin.getValue()
    val palette = prefs.palette(skin)
    val current = palette.getValue().takeIf(skin::supports) ?: skin.defaultPalette
    SectionHeader(stringResource(R.string.panel_shape))
    FuyaoSettingsGroup("", Modifier.selectableGroup()) {
        KeyboardSkin.entries.forEach { option ->
            FuyaoChoiceRow(stringResource(option.stringRes), null, option == skin,
                { if (option != skin) prefs.skin.setValue(option) })
        }
    }
    val pro = prefs.proStyle.getValue().takeIf { skin == KeyboardSkin.Material }
    if (pro != null) {
        ManagedSettings(prefs, prefs.managedPreferencesUi.filter { it.key == prefs.proStyle.key })
    }
    if (pro?.usesPalette != false) {
        SectionHeader(stringResource(R.string.panel_colors)) {
            FuyaoText(stringResource(current.stringRes), style = AppUiTheme.textStyles.body,
                color = AppUiTheme.palette.muted)
        }
        SettingsGroup {
            val outline = AppUiTheme.palette.foreground.copy(alpha = .2f)
            val groups = KeyboardPalette.entries.filter(skin::supports)
                .groupBy { palette ->
                    when {
                        palette.proOnly -> R.string.pro_colors
                        palette == KeyboardPalette.Original || palette == KeyboardPalette.Dynamic ||
                            palette == KeyboardPalette.Frost || palette == KeyboardPalette.AppleGlass -> R.string.palette_adaptive
                        palette in listOf(KeyboardPalette.Material3Light, KeyboardPalette.Material3Dark, KeyboardPalette.MaterialLight,
                            KeyboardPalette.MaterialDark, KeyboardPalette.GoogleBlueLight, KeyboardPalette.GoogleBlueDark,
                            KeyboardPalette.NoBackground) -> R.string.palette_modern
                        else -> R.string.palette_solid
                    }
                }
            groups.forEach { (heading, options) ->
                FuyaoText(stringResource(heading), Modifier.padding(start = 16.dp, top = 10.dp),
                    style = AppUiTheme.textStyles.body, color = AppUiTheme.palette.muted)
                FlowRow(
                    modifier = Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    options.forEach { item ->
                        val selected = current == item
                        val color = item.swatchColor?.let(::Color) ?: AppUiTheme.palette.accent
                        val label = stringResource(item.stringRes)
                        Box(Modifier.size(50.dp).selectable(selected, role = Role.RadioButton) {
                            palette.setValue(item)
                        }.semantics { contentDescription = label }.padding(3.dp)
                            .then(if (selected) Modifier.border(2.dp, AppUiTheme.palette.accent, CircleShape)
                                else Modifier).padding(5.dp).border(1.dp, outline, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Swatch(item, color)
                            if (item == KeyboardPalette.Original || item == KeyboardPalette.Dynamic) {
                                FuyaoIcon(ImageVector.vectorResource(if (item == KeyboardPalette.Original) R.drawable.ic_ms_restart_alt
                                    else R.drawable.ic_ms_palette), null, Modifier.size(20.dp),
                                    tint = AppUiTheme.palette.onAccent)
                            } else if (item == KeyboardPalette.NoBackground) {
                                // Say "no fill" instead of showing what looks like a missing swatch.
                                FuyaoIcon(ImageVector.vectorResource(R.drawable.ic_ms_visibility_off), null,
                                    Modifier.size(18.dp), tint = Color(0xff5f6368))
                            }
                        }
                    }
                }
            }
            if (skin == KeyboardSkin.Classic) {
                SettingsDestination(R.string.keyboard_skin_classic_themes) { openClassic() }
            }
        }
    }
    if (skin == KeyboardSkin.Classic && current == KeyboardPalette.Original) {
        val dayNight = setOf(prefs.followSystemDayNightTheme.key, prefs.lightModeTheme.key, prefs.darkModeTheme.key)
        ManagedSettings(prefs, prefs.managedPreferencesUi.filter { it.key in dayNight })
    }
}

/** A round swatch. Fixed palettes split along the 45° diagonal into their bar and accent
 * colors, so neighbors that share a bar color still differ at a glance. The borderless
 * palette shows a checkerboard. */
@Composable
private fun Swatch(palette: KeyboardPalette, color: Color) {
    Canvas(Modifier.fillMaxSize()) {
        val radius = size.minDimension / 2f
        if (palette == KeyboardPalette.NoBackground) {
            val cell = size.minDimension / 4f
            clipPath(Path().apply { addOval(Rect(0f, 0f, size.width, size.height)) }) {
                for (row in 0 until 4) for (column in 0 until 4) {
                    drawRect(if ((row + column) % 2 == 0) Color.White else Color(0xffdfe1e5),
                        topLeft = Offset(column * cell, row * cell), size = Size(cell + 1f, cell + 1f))
                }
            }
            return@Canvas
        }
        drawCircle(color, radius)
        val accent = palette.swatchAccentColor?.let(::Color) ?: return@Canvas
        if (accent == color) return@Canvas
        val reach = radius * 1.5f
        // The closed side of the diagonal that faces the lower right corner.
        val corner = Path().apply {
            moveTo(center.x, center.y)
            lineTo(center.x + reach, center.y - reach)
            lineTo(center.x + reach, center.y + reach)
            lineTo(center.x - reach, center.y + reach)
            close()
        }
        clipPath(corner) { drawCircle(accent, radius) }
    }
}

@Composable
internal fun KeycapOptions() {
    val prefs = ThemeManager.prefs
    rememberPreferenceRevision(prefs)
    val skin = prefs.skin.getValue()
    val current = prefs.palette(skin).getValue()
    val options = when (skin) {
        KeyboardSkin.Classic -> with(prefs) {
            listOf(keyBorder, keyBorderStroke, keyShadow, keyRippleEffect, keyRadius, keyHorizontalMargin,
                keyVerticalMargin)
        }
        KeyboardSkin.Material -> if (prefs.proStyle.getValue().usesPalette && current == KeyboardPalette.NoBackground) emptyList() else listOf(prefs.materialKeyBorders)
        KeyboardSkin.Apple -> if (current == KeyboardPalette.NoBackground) emptyList() else listOf(prefs.appleKeyBorders)
    }.map { it.key } + prefs.keys(skin).fields(
        AppPrefs.getInstance().keyboard.useSystemFont.getValue()
    ).map { it.key }
    ManagedSettings(prefs, prefs.managedPreferencesUi.filter { it.key in options })
}

@Composable
internal fun BackgroundOptions() = with(ThemeManager.prefs) {
    rememberPreferenceRevision(this)
    val transparent = blurKeyboard.getValue()
    SettingsGroup {
        FuyaoSwitchPreference(
            title = stringResource(R.string.transparent_keyboard),
            summary = stringResource(R.string.transparent_summary),
            checked = transparent, onChange = blurKeyboard::setValue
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
        FlowRow(Modifier.fillMaxWidth().FuyaoSettingsSurface().selectableGroup()
            .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            val current = hyperPanelRadius.getValue()
            listOf(0, 16, 24, 32).forEach { radius ->
                FuyaoFilterChip(
                    selected = current == radius,
                    onClick = { if (current != radius) hyperPanelRadius.setValue(radius) },
                    label = stringResource(R.string.radius_preset, radius)
                )
            }
        }
        NumberSetting(stringResource(R.string.hyper_panel_radius), hyperPanelRadius.getValue(),
            hyperPanelRadius.defaultValue, 0, 96, "dp", onChange = hyperPanelRadius::setValue)
    }
}

@Composable
internal fun SymbolLabelOptions() {
    val prefs = AppPrefs.getInstance().keyboard
    val theme = ThemeManager.prefs
    rememberPreferenceRevision(prefs)
    rememberPreferenceRevision(theme)
    val direction = prefs.swipeSymbolDirection.getValue()
    if (direction != SwipeSymbolDirection.Disabled) {
        if (direction == SwipeSymbolDirection.FuyaoKey || theme.skin.getValue() != KeyboardSkin.Classic) {
            SettingsGroup {
                FuyaoSwitchPreference(
                    title = stringResource(R.string.symbol_hints),
                    checked = theme.punctuationPosition.getValue() != PunctuationPosition.None,
                    onChange = { show ->
                        theme.punctuationPosition.setValue(if (show) PunctuationPosition.TopRight else PunctuationPosition.None)
                    }
                )
            }
        } else {
            ManagedSettings(theme, theme.managedPreferencesUi.filter { it.key == theme.punctuationPosition.key })
        }
    }
}
