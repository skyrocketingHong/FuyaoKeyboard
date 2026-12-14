// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import ing.fuyaoskyrocket.alwave.view.CapsuleSpectrumView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.input.voice.*
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.keyboard.ui.compose.SectionHeader
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
internal fun VoicePreferences.Wave.SpectrumOptions(
    view: CapsuleSpectrumView?, style: SpectrumStyle,
    draft: (Pair<ManagedPreference.PInt, Int>?) -> Unit
) {
    SettingsGroup {
        SwitchPreference(title = stringResource(R.string.voice_spectrum), checked = style.enabled,
            onCheckedChange = spectrum::setValue)
        if (style.enabled && view != null) MicrophoneTest(view, style)
    }
    if (!style.enabled) return

    @Composable fun adjust(field: ManagedPreference.PInt) {
        val ui = voicePrefs.managedPreferencesUi.first { it.key == field.key } as ManagedPreferenceUi.SeekBarInt
        val stored = field.getValue()
        NumberSetting(stringResource(ui.title), stored, ui.defaultValue, ui.min, ui.max, ui.unit, ui.step,
            onPreview = { draft(if (it == stored) null else field to it) },
            onChange = {
                field.setValue(it)
                draft(null)
            })
    }

    SectionHeader(stringResource(R.string.spectrum_bars))
    SettingsGroup {
        SwitchPreference(title = stringResource(R.string.spectrum_color), checked = style.color,
            onCheckedChange = color::setValue)
        SwitchPreference(title = stringResource(R.string.spectrum_thin), checked = style.thin,
            onCheckedChange = { draft(null); thin.setValue(it) })
        SwitchPreference(title = stringResource(R.string.voice_auto_bands), checked = style.automatic,
            onCheckedChange = { draft(null); automatic.setValue(it) })
        if (!style.automatic) adjust(bands)
        if (!style.thin) adjust(width)
        adjust(gap)
        adjust(height)
    }
    SectionHeader(stringResource(R.string.spectrum_response))
    SettingsGroup {
        adjust(gain)
        adjust(attack)
        adjust(gate)
    }
    TextButton(stringResource(R.string.voice_reset_wave), modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        onClick = { draft(null); reset() })
}

@Composable
private fun MicrophoneTest(view: CapsuleSpectrumView, style: SpectrumStyle) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val busy by VoiceRuntime.busy.collectAsState()
    var input by remember(view) { mutableStateOf<Microphone?>(null) }
    var job by remember(view) { mutableStateOf<Job?>(null) }
    var error by remember(view) { mutableStateOf<Problem?>(null) }
    SideEffect { input?.style = style }
    DisposableEffect(view) {
        onDispose { job?.cancel() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { job?.cancel() }

    TextButton(
        stringResource(if (input != null) R.string.voice_stop else R.string.voice_test_mic),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        enabled = input != null || busy == null,
        onClick = {
            val active = input
            when {
                active != null -> active.stop()
                !context.canRecord() -> context.requestVoicePermission()
                else -> {
                    error = null
                    val trace = Trace(Action.Microphone, voicePrefs.choice(), now())
                    val mic = Microphone(context, view, trace).also { it.style = style }
                    input = mic
                    job = scope.launch {
                        try {
                            VoiceRuntime.exclusive(trace) { mic.run(null, {}) { _, _ -> } }
                        } catch (e: Exception) {
                            error = e.problem()
                        } finally {
                            input = null
                        }
                    }
                }
            }
        }
    )
    error?.let { NoteText(context.problemLabel(it)) }
}
