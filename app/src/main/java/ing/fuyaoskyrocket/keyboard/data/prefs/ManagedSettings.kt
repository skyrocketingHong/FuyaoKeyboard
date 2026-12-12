/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.data.prefs

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.ManagedThemePreference
import ing.fuyaoskyrocket.keyboard.data.theme.ManagedThemePreferenceUi
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.ui.compose.ContinuousCornerShape
import ing.fuyaoskyrocket.keyboard.utils.InputMethodUtil
import kotlin.math.roundToInt

@Composable
fun ManagedSettings(
    provider: ManagedPreferenceProvider,
    entries: List<ManagedPreferenceUi> = provider.managedPreferencesUi
) {
    if (entries.isEmpty()) return
    fun snapshot() = provider.managedPreferences.mapValues { it.value.getValue() }
    var values by remember(provider) { mutableStateOf(snapshot()) }
    DisposableEffect(provider) {
        val listener = ManagedPreferenceProvider.OnChangeListener { values = snapshot() }
        provider.registerOnChangeListener(listener)
        onDispose { provider.unregisterOnChangeListener(listener) }
    }
    SettingsGroup {
        entries.forEachIndexed { index, entry ->
            key(entry.key) {
                if (index != 0) SettingsDivider()
                val preference = provider.managedPreferences.getValue(entry.key)
                val current = values.getValue(entry.key)
                val enabled = entry.isEnabled()
                when (entry) {
                    is ManagedPreferenceUi.Switch ->
                        SwitchRow(entry, preference as ManagedPreference.PBool, current as Boolean, enabled)
                    is ManagedPreferenceUi.StringList<*> ->
                        EnumRow(entry, preference, current, enabled)
                    is ManagedPreferenceUi.VoiceInputList ->
                        VoiceInputRow(entry, preference as ManagedPreference.PString, current as String, enabled)
                    is ManagedThemePreferenceUi -> {
                        val themes = ThemeManager.getAllThemes()
                        ChoiceRow(
                            entry.title, themes.map { it.name }, themes.indexOfFirst { it.name == (current as Theme).name },
                            enabled, themes
                        ) { (preference as ManagedThemePreference).setValue(themes[it]) }
                    }
                    is ManagedPreferenceUi.EditTextInt ->
                        IntegerRow(entry, preference as ManagedPreference.PInt, current as Int, enabled)
                    is ManagedPreferenceUi.SeekBarInt -> SliderRow(
                        entry.title, current as Int, entry.defaultValue, entry.min, entry.max,
                        entry.unit, entry.step, entry.defaultLabel, enabled
                    ) { first, _ -> (preference as ManagedPreference.PInt).setValue(first) }
                    is ManagedPreferenceUi.TwinSeekBarInt -> SliderRow(
                        entry.title, current as Int, entry.defaultValue, entry.min, entry.max,
                        entry.unit, entry.step, entry.defaultLabel, enabled,
                        entry, values.getValue(entry.secondaryKey) as Int
                    ) { first, second ->
                        preference.sharedPreferences.edit {
                            putInt(entry.key, first)
                            putInt(entry.secondaryKey, second)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsGroup(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ContinuousCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column { content() }
    }
}

@Composable
internal fun SettingsDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
internal fun SettingsAction(
    @StringRes title: Int,
    summary: String? = null,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val clickable = if (onLongClick == null) {
        Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        Modifier.combinedClickable(enabled = enabled, role = Role.Button, onClick = onClick, onLongClick = onLongClick)
    }
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = summary?.let { text -> { Text(text) } },
        modifier = clickable.alpha(if (enabled) 1f else 0.38f),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

@Composable
private fun SwitchRow(
    entry: ManagedPreferenceUi.Switch,
    preference: ManagedPreference.PBool,
    checked: Boolean,
    enabled: Boolean
) {
    var reset by rememberSaveable { mutableStateOf(false) }
    val resetLabel = stringResource(R.string.reset)
    ListItem(
        headlineContent = { Text(stringResource(entry.title)) },
        supportingContent = entry.summary?.let { id -> { Text(stringResource(id)) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
            .combinedClickable(
                enabled = enabled,
                role = Role.Switch,
                onLongClickLabel = resetLabel,
                onLongClick = { reset = true },
                onClick = { preference.setValue(!checked) }
            )
            .semantics { toggleableState = ToggleableState(checked) }
            .alpha(if (enabled) 1f else 0.38f)
    )
    if (reset && enabled) {
        AlertDialog(
            onDismissRequest = { reset = false },
            title = { Text(stringResource(entry.title)) },
            text = { Text(stringResource(R.string.whether_reset_switch_preference)) },
            confirmButton = {
                TextButton(onClick = { preference.setValue(entry.defaultValue); reset = false }) {
                    Text(resetLabel)
                }
            },
            dismissButton = { CancelButton { reset = false } }
        )
    }
}

@Composable
private fun <T : Any> EnumRow(
    entry: ManagedPreferenceUi.StringList<T>,
    preference: ManagedPreference<*>,
    current: Any,
    enabled: Boolean
) {
    val labels = entry.entryLabels.map { stringResource(it) }
    // The descriptor and codec are registered together by ManagedPreferenceCategory.list.
    @Suppress("UNCHECKED_CAST")
    val bound = preference as ManagedPreference.PStringLike<T>
    ChoiceRow(entry.title, labels, entry.entryValues.indexOfFirst { it == current }, enabled) {
        bound.setValue(entry.entryValues[it])
    }
}

@Composable
private fun VoiceInputRow(
    entry: ManagedPreferenceUi.VoiceInputList,
    preference: ManagedPreference.PString,
    current: String,
    enabled: Boolean
) {
    val context = LocalContext.current
    val options = remember(context) {
        InputMethodUtil.listVoiceInputMethods().map { it.first.id to it.first.loadLabel(context.packageManager).toString() }
    }
    val labels = listOf(stringResource(R.string.system_default)) + options.map { it.second }
    val values = listOf("") + options.map { it.first }
    ChoiceRow(entry.title, labels, values.indexOf(current), enabled) { preference.setValue(values[it]) }
}

@Composable
private fun ChoiceRow(
    @StringRes title: Int,
    labels: List<String>,
    selected: Int,
    enabled: Boolean,
    themes: List<Theme>? = null,
    choose: (Int) -> Unit
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    SettingsAction(title, labels.getOrNull(selected) ?: stringResource(R.string._not_available_), enabled) {
        visible = true
    }
    if (!visible || !enabled) return
    AlertDialog(
        onDismissRequest = { visible = false },
        title = { Text(stringResource(title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                labels.forEachIndexed { index, label ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(selected == index, role = Role.RadioButton) {
                                choose(index)
                                visible = false
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected == index, onClick = null)
                        themes?.get(index)?.let {
                            Spacer(Modifier.padding(start = 12.dp).size(20.dp).background(Color(it.accentKeyBackgroundColor), CircleShape))
                        }
                        Text(label, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = { CancelButton { visible = false } }
    )
}

@Composable
private fun IntegerRow(
    entry: ManagedPreferenceUi.EditTextInt,
    preference: ManagedPreference.PInt,
    current: Int,
    enabled: Boolean
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    SettingsAction(entry.title, formatNumber(current, entry.unit), enabled) { visible = true }
    if (!visible || !enabled) return
    var text by rememberSaveable { mutableStateOf(current.toString()) }
    val input = text.toIntOrNull()?.takeIf { it in entry.min..entry.max }
    AlertDialog(
        onDismissRequest = { visible = false },
        title = { Text(stringResource(entry.title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (entry.min >= 0) KeyboardType.Number else KeyboardType.Text
                ),
                singleLine = true,
                isError = input == null,
                supportingText = { Text("${entry.min}–${entry.max}") },
                suffix = if (entry.unit.isEmpty()) null else ({ Text(entry.unit) })
            )
        },
        confirmButton = {
            TextButton(
                enabled = input != null,
                onClick = { input?.let { preference.setValue(it) }; visible = false }
            ) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = { CancelButton { visible = false } }
    )
}

private fun formatNumber(value: Int, unit: String): String = if (unit.isBlank()) value.toString() else "$value $unit"

@Composable
private fun SliderRow(
    @StringRes title: Int,
    current: Int,
    default: Int,
    min: Int,
    max: Int,
    unit: String,
    step: Int,
    @StringRes defaultLabel: Int?,
    enabled: Boolean,
    twin: ManagedPreferenceUi.TwinSeekBarInt? = null,
    secondary: Int = 0,
    apply: (Int, Int) -> Unit
) {
    val defaultText = defaultLabel?.let { stringResource(it) }
    fun format(value: Int, fallback: Int) = if (value == fallback && defaultText != null) defaultText
        else formatNumber(value, unit)

    val firstLabel = twin?.let { stringResource(it.label) }
    val secondLabel = twin?.let { stringResource(it.secondaryLabel) }
    val summary = if (twin == null) format(current, default) else
        "$firstLabel ${format(current, default)} · $secondLabel ${format(secondary, twin.secondaryDefaultValue)}"
    var visible by rememberSaveable { mutableStateOf(false) }
    SettingsAction(title, summary, enabled) { visible = true }
    if (!visible || !enabled) return
    var first by rememberSaveable { mutableIntStateOf(current.coerceIn(min, max)) }
    var second by rememberSaveable { mutableIntStateOf(secondary.coerceIn(min, max)) }
    AlertDialog(
        onDismissRequest = { visible = false },
        title = { Text(stringResource(title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val label = firstLabel ?: stringResource(title)
                SettingSlider(label, format(first, default), first, min, max, step) { first = it }
                if (twin != null) {
                    SettingSlider(
                        stringResource(twin.secondaryLabel), format(second, twin.secondaryDefaultValue),
                        second, min, max, step
                    ) { second = it }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { apply(first, second); visible = false }) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = { apply(default, twin?.secondaryDefaultValue ?: 0); visible = false }) {
                Text(stringResource(R.string.default_))
            }
            CancelButton { visible = false }
        }
    )
}

@Composable
internal fun SettingSlider(
    label: String,
    valueLabel: String,
    value: Int,
    min: Int,
    max: Int,
    step: Int,
    onChange: (Int) -> Unit
) {
    Text("$label · $valueLabel", style = MaterialTheme.typography.bodyMedium)
    Slider(
        value = value.toFloat(),
        valueRange = min.toFloat()..max.toFloat(),
        steps = ((max - min) / step - 1).coerceAtLeast(0),
        onValueChange = { onChange(it.roundToInt()) },
        modifier = Modifier.semantics {
            contentDescription = label
            stateDescription = valueLabel
        }
    )
}

@Composable
private fun CancelButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(android.R.string.cancel)) }
}
