/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.data.prefs

import ing.fuyaoskyrocket.ui.AppUiTheme
import ing.fuyaoskyrocket.ui.component.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import ing.fuyaoskyrocket.ui.component.FuyaoSwitchPreference
import ing.fuyaoskyrocket.ui.component.FuyaoChoicePreference
import ing.fuyaoskyrocket.ui.component.AppPreferenceOption

import androidx.annotation.StringRes
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndSelectAll
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.theme.ManagedThemePreference
import ing.fuyaoskyrocket.keyboard.data.theme.ManagedThemePreferenceUi
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

/** A change can also affect a sibling's visibility. Keep one registration per group. */
@Composable
internal fun rememberPreferenceRevision(provider: ManagedPreferenceProvider): Int {
    var revision by remember(provider) { mutableIntStateOf(0) }
    DisposableEffect(provider) {
        val listener = ManagedPreferenceProvider.OnChangeListener { revision++ }
        provider.registerOnChangeListener(listener)
        onDispose { provider.unregisterOnChangeListener(listener) }
    }
    return revision
}

@Composable
internal fun ManagedPreferenceCategory.PreferenceGroup(
    @StringRes title: Int?, vararg fields: ManagedPreference<*>,
    previewNumber: ((ManagedPreference.PInt, Int?) -> Unit)? = null
) {
    val rows = remember(this) { managedPreferencesUi.associateBy { it.key } }
    ManagedSettings(this, fields.mapNotNull { rows[it.key] }, title, previewNumber)
}

@Composable
fun ManagedSettings(
    provider: ManagedPreferenceProvider,
    entries: List<ManagedPreferenceUi> = provider.managedPreferencesUi,
    @StringRes groupTitle: Int? = null,
    previewNumber: ((ManagedPreference.PInt, Int?) -> Unit)? = null
) {
    val revision = rememberPreferenceRevision(provider)
    val visible = remember(provider, entries, revision) { entries.filter { it.isEnabled() } }
    if (visible.isEmpty()) return
    FuyaoSettingsGroup(groupTitle?.let { stringResource(it) }.orEmpty()) {
        visible.forEach { entry ->
            key(entry.key) {
                val preference = provider.managedPreferences.getValue(entry.key)
                val current = remember(preference, revision) { preference.getValue() }
                when (entry) {
                    is ManagedPreferenceUi.Switch -> SwitchRow(entry, preference as ManagedPreference.PBool, current as Boolean)
                    is ManagedPreferenceUi.StringList<*> -> EnumRow(entry, preference, current)
                    is ManagedThemePreferenceUi -> {
                        val themes = ThemeManager.getAllThemes()
                        ChoiceRow(entry.title, themes.map { it.name },
                            themes.indexOfFirst { it.name == (current as Theme).name }
                        ) { (preference as ManagedThemePreference).setValue(themes[it]) }
                    }
                    is ManagedPreferenceUi.EditTextInt ->
                        IntegerRow(entry, preference as ManagedPreference.PInt, current as Int)
                    is ManagedPreferenceUi.SeekBarInt -> NumberSetting(
                        stringResource(entry.title), current as Int, entry.defaultValue, entry.min,
                        entry.max, entry.unit, entry.step, entry.defaultLabel,
                        onPreview = { previewNumber?.invoke(preference as ManagedPreference.PInt, it.takeUnless { it == current }) }
                    ) {
                        (preference as ManagedPreference.PInt).setValue(it)
                        previewNumber?.invoke(preference, null)
                    }
                    is ManagedPreferenceUi.TwinSeekBarInt -> {
                        val secondary = provider.managedPreferences.getValue(entry.secondaryKey) as ManagedPreference.PInt
                        val value = remember(secondary, revision) { secondary.getValue() }
                        val title = stringResource(entry.title)
                        @Composable
                        fun paired(pref: ManagedPreference.PInt, label: Int, v: Int) {
                            NumberSetting(
                                settingLabel(title, stringResource(label)), v, pref.defaultValue,
                                entry.min, entry.max, entry.unit, entry.step, entry.defaultLabel,
                                onPreview = { previewNumber?.invoke(pref, it.takeUnless { it == v }) },
                                onReset = {
                                    pref.sharedPreferences.edit { remove(pref.key) }
                                    previewNumber?.invoke(pref, null)
                                },
                                onChange = { pref.setValue(it); previewNumber?.invoke(pref, null) }
                            )
                        }
                        paired(preference as ManagedPreference.PInt, entry.label, current as Int)
                        paired(secondary, entry.secondaryLabel, value)
                    }
                    else -> error("Unknown preference type: ${entry.javaClass.simpleName}")
                }
            }
        }
    }
}

@Composable
internal fun SettingsGroup(content: @Composable () -> Unit) {
    FuyaoSettingsGroup("") {
        content()
    }
}

@Composable
internal fun SettingsDivider() {
    FuyaoDivider(Modifier.padding(horizontal = 16.dp))
}

@Composable
internal fun SettingsDestination(
    @StringRes title: Int,
    summary: String? = null,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val modifier = if (onLongClick == null) Modifier else Modifier.combinedClickable(
        enabled = enabled, role = Role.Button, onLongClick = onLongClick, onClick = onClick
    )
    if (enabled && onLongClick == null) FuyaoNavigationPreference(stringResource(title), onClick, summary)
    else FuyaoPreference(stringResource(title), modifier, summary = summary,
        titleColor = if (enabled) AppUiTheme.palette.foreground else AppUiTheme.palette.muted,
        trailing = { FuyaoRowAffordance(true) })
}

@Composable
internal fun SettingsAction(
    @StringRes title: Int,
    enabled: Boolean = true,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    val modifier = Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(horizontal = 16.dp, vertical = 8.dp)
    if (destructive) FuyaoOutlinedButton(stringResource(title), onClick, modifier, enabled)
    else FuyaoTonalButton(stringResource(title), onClick, modifier, enabled)
}

/** Keep equal-width actions together when the available text width permits it. */
@Composable
internal fun SettingsActionRow(content: @Composable FlowRowScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().FuyaoSettingsSurface().padding(horizontal = 16.dp, vertical = 8.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            maxItemsInEachRow = if (maxWidth < 264.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) 1 else 2,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}

@Composable
private fun SwitchRow(entry: ManagedPreferenceUi.Switch, preference: ManagedPreference.PBool, checked: Boolean) {
    var reset by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(entry.title)
    val icon = when (entry.title) {
        R.string.lm_context -> R.drawable.ic_ms_chat_bubble
        R.string.lm_sentences -> R.drawable.ic_ms_segment
        R.string.lm_correction -> R.drawable.ic_ms_edit
        R.string.lm_next -> R.drawable.ic_ms_auto_awesome
        R.string.lm_phrases -> R.drawable.ic_ms_speaker_notes
        R.string.lm_learning -> R.drawable.ic_ms_history
        else -> null
    }
    FuyaoSwitchPreference(
        checked = checked, onChange = preference::setValue, title = title,
        materialIcon = icon?.let { ImageVector.vectorResource(it) },
        summary = entry.summary?.let { stringResource(it) },
        modifier = Modifier.pointerInput(entry.key) {
            // Observe the press without consuming a normal tap intended for SwitchPreference.
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (awaitLongPressOrCancellation(down.id) != null) {
                    reset = true
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            }
        }
    )
    FuyaoConfirmDialog(reset, title, stringResource(R.string.whether_reset_switch_preference),
        stringResource(R.string.reset), stringResource(android.R.string.cancel), {
            preference.sharedPreferences.edit { remove(entry.key) }
            reset = false
        }, { reset = false })
}

@Composable
private fun <T : Any> EnumRow(entry: ManagedPreferenceUi.StringList<T>, preference: ManagedPreference<*>, current: Any) {
    @Suppress("UNCHECKED_CAST")
    val bound = preference as ManagedPreference.PStringLike<T>
    ChoiceRow(entry.title, entry.entryLabels.map { stringResource(it) }, entry.entryValues.indexOfFirst { it == current }) {
        bound.setValue(entry.entryValues[it])
    }
}

@Composable
private fun ChoiceRow(@StringRes title: Int, labels: List<String>, selected: Int, choose: (Int) -> Unit) {
    if (labels.isEmpty()) return
    FuyaoChoicePreference(
        title = stringResource(title), selected = selected.coerceIn(labels.indices),
        options = labels.mapIndexed { index, text -> AppPreferenceOption(index, text) },
        onSelected = { index, _ -> if (index in labels.indices) choose(index) }
    )
}

@Composable
private fun settingLabel(title: String, variant: String) = stringResource(R.string.setting_variant, title, variant)

@Composable
private fun IntegerRow(entry: ManagedPreferenceUi.EditTextInt, preference: ManagedPreference.PInt, current: Int) {
    NumericEditor(stringResource(entry.title), current, entry.min, entry.max, entry.unit, preference::setValue) { open ->
        FuyaoPreference(stringResource(entry.title), summary = formatNumber(current, entry.unit), onClick = open,
            trailing = { FuyaoIcon(ImageVector.vectorResource(R.drawable.ic_ms_edit), null) })
    }
}

internal fun parseSettingNumber(text: String, min: Int, max: Int) =
    text.trim().toIntOrNull()?.takeIf { it in min..max }

@Composable
private fun NumericEditor(
    title: String, value: Int, min: Int, max: Int, unit: String,
    apply: (Int) -> Unit, trigger: @Composable (() -> Unit) -> Unit
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    val state = rememberTextFieldState()
    trigger {
        state.setTextAndSelectAll(value.toString())
        visible = true
    }
    val controller = LocalSoftwareKeyboardController.current
    fun close() {
        controller?.hide()
        visible = false
    }
    FuyaoDialog(show = visible, onDismissRequest = ::close, title = title) {
        val input = parseSettingNumber(state.text.toString(), min, max)
        val focus = remember { FocusRequester() }
        val window = LocalWindowInfo.current
        LaunchedEffect(visible, window) {
            if (!visible) return@LaunchedEffect
            withFrameNanos { }
            snapshotFlow { window.isWindowFocused }.first { it }
            if (focus.requestFocus()) controller?.show()
        }
        fun confirm() {
            if (input != null) {
                close()
                apply(input)
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            val range = "$min–$max $unit".trimEnd()
            FuyaoTextField(
                state = state, modifier = Modifier.focusRequester(focus).fillMaxWidth(),
                label = range, lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (min >= 0) KeyboardType.Number else KeyboardType.Text
                ),
                onKeyboardAction = { confirm() }
            )
            if (input == null) FuyaoText(stringResource(R.string.number_range_error, range),
                color = AppUiTheme.errorText)
            Spacer(Modifier.height(16.dp))
            DialogButtons(stringResource(android.R.string.ok), input != null, ::close, accept = ::confirm)
        }
    }
}

@Composable
internal fun DialogButtons(
    confirm: String, enabled: Boolean, dismiss: () -> Unit,
    destructive: Boolean = false, cancel: String = stringResource(android.R.string.cancel),
    accept: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        FuyaoTextButton(cancel, onClick = dismiss, modifier = Modifier.weight(1f))
        if (destructive) FuyaoOutlinedButton(confirm, accept, Modifier.weight(1f), enabled = enabled)
        else FuyaoButton(confirm, accept, Modifier.weight(1f), enabled = enabled)
    }
}

private fun formatNumber(value: Int, unit: String) = if (unit.isBlank()) value.toString() else "$value $unit"

/** Keep frame-by-frame dragging local. One write on release avoids rebuilding the IME per pixel. */
@Composable
internal fun NumberSetting(
    label: String, value: Int, default: Int, min: Int, max: Int,
    unit: String = "", step: Int = 1, @StringRes defaultLabel: Int? = null,
    @StringRes zeroLabel: Int? = null, resetAvailable: Boolean = value != default, onReset: (() -> Unit)? = null,
    onPreview: ((Int) -> Unit)? = null,
    onChange: (Int) -> Unit
) {
    var draft by remember(value, min, max) { mutableIntStateOf(value.coerceIn(min, max)) }
    val display = when {
        draft == 0 && zeroLabel != null -> stringResource(zeroLabel)
        draft == default && defaultLabel != null -> stringResource(defaultLabel)
        else -> formatNumber(draft, unit)
    }
    NumericEditor(label, draft, min, max, unit, { draft = it; onChange(it) }) { open ->
        FuyaoSliderPreference(
            title = label, value = draft.toFloat(), display = display, valueRange = min.toFloat()..max.toFloat(),
            steps = ((max - min) / step - 1).coerceAtLeast(0),
            onChange = {
                draft = it.roundToInt().coerceIn(min, max)
                onPreview?.invoke(draft)
            },
            onValueChangeFinished = { if (draft != value) onChange(draft) },
            onEdit = open,
            actions = {
                FuyaoIconButton({
                    draft = default.coerceIn(min, max)
                    if (onReset != null) onReset() else onChange(draft)
                }, Modifier.size(48.dp), enabled = resetAvailable) {
                    FuyaoIcon(ImageVector.vectorResource(R.drawable.ic_ms_restart_alt),
                        stringResource(R.string.reset), Modifier.size(20.dp))
                }
            },
        )
    }
}
