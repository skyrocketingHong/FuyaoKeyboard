// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.ui.main.settings.behavior

import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.*
import ing.fuyaoskyrocket.keyboard.input.voice.*
import ing.fuyaoskyrocket.keyboard.ui.compose.*
import ing.fuyaoskyrocket.keyboard.ui.main.settings.SettingsRoute
import ing.fuyaoskyrocket.keyboard.utils.navigateWithAnim
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

class VoiceSettingsFragment : ComposeFragment(R.string.voice_input_title) {
    @Composable override fun Content() {
        val prefs = voicePrefs
        rememberPreferenceRevision(prefs)
        DisposableEffect(prefs) {
            val change = ManagedPreferenceProvider.OnChangeListener { key ->
                when (key) {
                    prefs.device.key, prefs.normalize.key, prefs.language.key ->
                        VoiceRuntime.release(Release.Switch, cancel = true)
                    prefs.retention.key, prefs.timeout.key -> VoiceRuntime.reschedule()
                }
            }
            prefs.registerOnChangeListener(change)
            onDispose { prefs.unregisterOnChangeListener(change) }
        }
        SettingsScreen {
            with(prefs) {
                SectionHeader(stringResource(R.string.voice_dictation))
                SettingsGroup {
                    OverlayDropdownPreference(
                        title = stringResource(R.string.voice_language),
                        items = Language.entries.map { stringResource(it.stringRes) },
                        selectedIndex = language.getValue().ordinal,
                        onSelectedIndexChange = { language.setValue(Language.entries[it]) }
                    )
                    OverlayDropdownPreference(
                        title = stringResource(R.string.voice_insert_mode),
                        items = listOf(stringResource(R.string.voice_manual), stringResource(R.string.voice_instant),
                            stringResource(R.string.voice_live)),
                        selectedIndex = if (live.getValue()) 2 else if (autoCommit.getValue()) 1 else 0,
                        onSelectedIndexChange = ::setInsertMode
                    )
                    SwitchPreference(title = stringResource(R.string.voice_itn),
                        checked = normalize.getValue(), onCheckedChange = normalize::setValue)
                    SwitchPreference(title = stringResource(R.string.voice_continuous),
                        checked = continuous.getValue(), onCheckedChange = continuous::setValue)
                }
                SectionHeader(stringResource(R.string.voice_inference))
                SettingsGroup {
                    OverlayDropdownPreference(
                        title = stringResource(R.string.voice_backend),
                        items = Device.entries.map { stringResource(it.stringRes) },
                        selectedIndex = device.getValue().ordinal,
                        onSelectedIndexChange = { device.setValue(Device.entries[it]) }
                    )
                    SettingsAction(R.string.voice_models, MODEL) { navigateWithAnim(SettingsRoute.VoiceModels) }
                }
                SectionHeader(stringResource(R.string.voice_speech_segments))
                ManagedSettings(prefs, managedPreferencesUi.filter {
                    it.key == detection.key || it.key == silence.key || it.key == threshold.key
                })
                SectionHeader(stringResource(R.string.voice_memory_group))
                ManagedSettings(prefs, managedPreferencesUi.filter { it.key == retention.key || it.key == timeout.key })
                SettingsGroup {
                    SettingsAction(R.string.voice_diagnostics) { navigateWithAnim(SettingsRoute.VoiceDiagnostics) }
                }
            }
        }
    }
}
