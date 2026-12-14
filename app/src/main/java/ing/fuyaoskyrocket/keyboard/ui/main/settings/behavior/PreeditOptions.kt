// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.prefs.NumberSetting
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.data.prefs.rememberPreferenceRevision
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditBackground
import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditMode
import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditStyle
import ing.fuyaoskyrocket.keyboard.input.preedit.preeditDefaultTransparency
import ing.fuyaoskyrocket.keyboard.input.preedit.preeditStyle
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference

@Composable
internal fun PreeditOptions(preview: (PreeditStyle?) -> Unit) = with(AppPrefs.getInstance().keyboard) {
    val revision = rememberPreferenceRevision(this)
    val themeRevision = rememberPreferenceRevision(ThemeManager.prefs)
    val theme = remember(themeRevision, LocalConfiguration.current) {
        ThemeManager.keyboardTheme
    }
    val style = remember(revision, themeRevision, theme) { preeditStyle(theme) }
    @Composable
    fun slider(
        label: Int, field: ManagedPreference.PInt, value: Int, range: IntRange, unit: String = "dp",
        default: Int = field.defaultValue, change: (Int) -> PreeditStyle
    ) {
        NumberSetting(
            stringResource(label), value, default, range.first, range.last, unit,
            resetAvailable = field.getValue() != field.defaultValue,
            onPreview = { preview(if (it == value) null else change(it)) },
            onReset = {
                preview(null)
                field.sharedPreferences.edit { remove(field.key) }
            }
        ) {
            preview(null)
            field.setValue(it)
        }
    }
    SectionHeader(stringResource(R.string.preedit_title))
    SettingsGroup {
        val modes = PreeditMode.entries
        OverlayDropdownPreference(
            title = stringResource(R.string.preedit_mode),
            items = modes.map { stringResource(it.stringRes) },
            selectedIndex = modes.indexOf(style.mode),
            onSelectedIndexChange = { preview(null); preeditMode.setValue(modes[it]) }
        )
        if (!style.integrated) {
            val backgrounds = PreeditBackground.entries
            OverlayDropdownPreference(
                title = stringResource(R.string.preedit_background),
                items = backgrounds.map { stringResource(it.stringRes) },
                selectedIndex = backgrounds.indexOf(style.background),
                onSelectedIndexChange = { preview(null); preeditBackground.setValue(backgrounds[it]) }
            )
        }
        if (!style.integrated && style.background != PreeditBackground.None) {
            slider(R.string.hyper_blur_radius, preeditBlurRadius, style.blurDp, PreeditStyle.blurRange) {
                style.copy(blurDp = it)
            }
            slider(R.string.preedit_transparency, preeditTransparency, style.transparency,
                PreeditStyle.transparencyRange, "%", theme.preeditDefaultTransparency()) { style.copy(transparency = it) }
            slider(R.string.preedit_radius, preeditRadius, style.radiusDp, PreeditStyle.radiusRange) { style.copy(radiusDp = it) }
        }
        slider(R.string.preedit_font, preeditFontSize, style.fontSp, PreeditStyle.fontRange, "sp") { style.copy(fontSp = it) }
        slider(R.string.preedit_inset, preeditInset, style.insetDp, PreeditStyle.insetRange) { style.copy(insetDp = it) }
        slider(R.string.preedit_padding_horizontal, preeditHorizontalPadding, style.horizontalDp,
            PreeditStyle.horizontalRange) { style.copy(horizontalDp = it) }
        slider(R.string.preedit_padding_vertical, preeditVerticalPadding, style.verticalDp,
            PreeditStyle.verticalRange) { style.copy(verticalDp = it) }
    }
}
