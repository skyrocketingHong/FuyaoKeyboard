/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.data.prefs

import androidx.annotation.StringRes
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import kotlinx.coroutines.flow.first
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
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
import ing.fuyaoskyrocket.keyboard.input.keyboard.maxKeyboardSidePaddingDp
import ing.fuyaoskyrocket.keyboard.utils.InputMethodUtil
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.window.WindowDialog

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
fun ManagedSettings(
    provider: ManagedPreferenceProvider,
    entries: List<ManagedPreferenceUi> = provider.managedPreferencesUi
) {
    val revision = rememberPreferenceRevision(provider)
    val visible = remember(provider, entries, revision) { entries.filter { it.isEnabled() } }
    if (visible.isEmpty()) return
    SettingsGroup {
        visible.forEach { entry ->
            key(entry.key) {
                val preference = provider.managedPreferences.getValue(entry.key)
                val current = remember(preference, revision) { preference.getValue() }
                when (entry) {
                    is ManagedPreferenceUi.Switch -> SwitchRow(entry, preference as ManagedPreference.PBool, current as Boolean)
                    is ManagedPreferenceUi.StringList<*> -> EnumRow(entry, preference, current)
                    is ManagedPreferenceUi.VoiceInputList ->
                        VoiceInputRow(entry, preference as ManagedPreference.PString, current as String)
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
                        entry.max, entry.unit, entry.step, entry.defaultLabel
                    ) { (preference as ManagedPreference.PInt).setValue(it) }
                    is ManagedPreferenceUi.TwinSeekBarInt -> {
                        val secondary = provider.managedPreferences.getValue(entry.secondaryKey) as ManagedPreference.PInt
                        val value = remember(secondary, revision) { secondary.getValue() }
                        val title = stringResource(entry.title)
                        val height = entry.title == R.string.keyboard_height
                        val config = LocalConfiguration.current
                        fun limit(landscape: Boolean): Int {
                            if (entry.title != R.string.keyboard_side_padding) return entry.max
                            val w = config.screenWidthDp
                            val h = config.screenHeightDp
                            return maxKeyboardSidePaddingDp(if (landscape) maxOf(w, h) else minOf(w, h))
                                .coerceAtLeast(1)
                        }
                        @Composable
                        fun paired(pref: ManagedPreference.PInt, label: Int, v: Int, max: Int) {
                            val explicit = pref.sharedPreferences.contains(pref.key)
                            NumberSetting(
                                settingLabel(title, stringResource(label)), v, pref.defaultValue,
                                entry.min, max, entry.unit, entry.step,
                                if (height && !explicit) R.string.automatic else entry.defaultLabel,
                                resetAvailable = if (height) explicit else v != pref.defaultValue,
                                onReset = { pref.sharedPreferences.edit { remove(pref.key) } },
                                onChange = pref::setValue
                            )
                        }
                        paired(preference as ManagedPreference.PInt, entry.label, current as Int, limit(false))
                        paired(secondary, entry.secondaryLabel, value, limit(true))
                    }
                    else -> error("Unknown preference type: ${entry.javaClass.simpleName}")
                }
            }
        }
    }
}

@Composable
internal fun SettingsGroup(content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
        content()
    }
}

@Composable
internal fun SettingsDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
}

@Composable
internal fun SettingsAction(
    @StringRes title: Int,
    summary: String? = null,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val modifier = if (onLongClick == null) Modifier else Modifier.combinedClickable(
        enabled = enabled, role = Role.Button, onLongClick = onLongClick, onClick = onClick
    )
    ArrowPreference(
        title = stringResource(title), summary = summary, enabled = enabled,
        modifier = modifier, onClick = if (onLongClick == null) onClick else null
    )
}

@Composable
private fun SwitchRow(entry: ManagedPreferenceUi.Switch, preference: ManagedPreference.PBool, checked: Boolean) {
    var reset by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(entry.title)
    SwitchPreference(
        checked = checked, onCheckedChange = preference::setValue, title = title,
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
    WindowDialog(
        show = reset, onDismissRequest = { reset = false }, title = title,
        summary = stringResource(R.string.whether_reset_switch_preference)
    ) {
        DialogButtons(stringResource(R.string.reset), true, { reset = false }) {
            preference.sharedPreferences.edit { remove(entry.key) }
            reset = false
        }
    }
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
private fun VoiceInputRow(
    entry: ManagedPreferenceUi.VoiceInputList,
    preference: ManagedPreference.PString,
    current: String
) {
    val context = LocalContext.current
    val options by produceState<List<Pair<String, String>>>(emptyList(), context) {
        value = withContext(Dispatchers.IO) {
            InputMethodUtil.listVoiceInputMethods().mapNotNull { (info, _) ->
                try {
                    info.id to info.loadLabel(context.packageManager).toString()
                } catch (_: RuntimeException) {
                    null // A package may disappear between listing and resolving its label.
                }
            }
        }
    }
    val labels = listOf(stringResource(R.string.system_default)) + options.map { it.second }
    val values = listOf("") + options.map { it.first }
    ChoiceRow(entry.title, labels, values.indexOf(current)) { preference.setValue(values[it]) }
}

@Composable
private fun ChoiceRow(@StringRes title: Int, labels: List<String>, selected: Int, choose: (Int) -> Unit) {
    if (labels.isEmpty()) return
    OverlayDropdownPreference(
        title = stringResource(title), items = labels, selectedIndex = selected.coerceIn(labels.indices),
        onSelectedIndexChange = { index -> if (index in labels.indices) choose(index) }
    )
}

@Composable
private fun settingLabel(title: String, variant: String) = stringResource(R.string.setting_variant, title, variant)

@Composable
private fun IntegerRow(entry: ManagedPreferenceUi.EditTextInt, preference: ManagedPreference.PInt, current: Int) {
    NumericEditor(stringResource(entry.title), current, entry.min, entry.max, entry.unit, preference::setValue) { open ->
        SettingsAction(entry.title, formatNumber(current, entry.unit), onClick = open)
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
    OverlayDialog(show = visible, onDismissRequest = ::close, title = title) {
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
            TextField(
                state = state, modifier = Modifier.focusRequester(focus).fillMaxWidth(),
                label = range, lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (min >= 0) KeyboardType.Number else KeyboardType.Text
                ),
                onKeyboardAction = { confirm() }
            )
            if (input == null) Text(stringResource(R.string.number_range_error, range),
                color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.error)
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
        TextButton(cancel, onClick = dismiss, modifier = Modifier.weight(1f))
        TextButton(confirm, onClick = accept, enabled = enabled, modifier = Modifier.weight(1f),
            colors = if (destructive) ButtonDefaults.textButtonColors(
                color = MiuixTheme.colorScheme.error, textColor = MiuixTheme.colorScheme.onError
            ) else ButtonDefaults.textButtonColorsPrimary())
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
        SliderPreference(
            title = label, value = draft.toFloat(), valueText = display,
            onClick = open, valueRange = min.toFloat()..max.toFloat(),
            steps = ((max - min) / step - 1).coerceAtLeast(0),
            onValueChange = {
                draft = it.roundToInt().coerceIn(min, max)
                onPreview?.invoke(draft)
            },
            onValueChangeFinished = { if (draft != value) onChange(draft) },
            endActions = if (!resetAvailable) null else ({
                IconButton(onClick = {
                    draft = default.coerceIn(min, max)
                    if (onReset != null) onReset() else onChange(draft)
                }) {
                    Icon(androidx.compose.ui.res.painterResource(R.drawable.gb_key_undo),
                        stringResource(R.string.reset), Modifier.size(20.dp),
                        tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
                }
            })
        )
    }
}
